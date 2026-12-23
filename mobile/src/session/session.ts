import { callApi, type ApiResult } from '../api/callApi';
import { checkHealth } from '../api/checkHealth';
import {
  acceptPrivacyNotice,
  deleteMe,
  getMe,
  logout,
  refreshSession,
  type Me,
  type Tokens,
} from '../api/generated';
import { createClient, type Client } from '../api/generated/client';
import { tokenStore, type SessionTokens } from './tokenStore';

export type SessionState =
  | { status: 'loading' }
  | { status: 'signedOut'; reason: SignedOutReason }
  | {
      status: 'signedIn';
      demo: boolean;
      /** Only in memory. Null until the server answers. */
      profile: Me | null;
      /** The last attempt to read the profile got no valid answer. */
      profileFailed: boolean;
      /** The person must accept the current privacy notice before going on. */
      noticeOutdated: boolean;
    };

/**
 * Null if the person signed out or never signed in. `ended` if the server closed the session, and
 * `maybeDeleted` if it did so after a deletion of the account whose answer was lost.
 */
export type SignedOutReason = 'ended' | 'deleted' | 'maybeDeleted' | null;

export type AcceptResult = 'accepted' | 'changed' | 'offline' | 'unavailable';

export type DeleteResult = 'deleted' | 'permissionExpired' | 'offline' | 'unavailable';

/** Renews a little early, so the token does not expire on its way to the server. */
const EXPIRY_MARGIN_MS = 30_000;

/** For requests with a session: longer than waking up the server and renewing the tokens. */
export const SESSION_TIMEOUT_MS = 150_000;

const NOTICE_OUTDATED = '/problems/privacy-notice-outdated';

const REFRESH_TOKEN = /^app_rt_[A-Za-z0-9_-]{43}$/;

type SignedIn = Extract<SessionState, { status: 'signedIn' }>;

interface Renewal {
  from: SessionTokens;
  /** Null if the session goes on without new tokens, or if it ended. */
  result: Promise<SessionTokens | null>;
}

/** Keeps the session of the person. The screens only see its state. */
export class Session {
  /** Sends the access token, and renews the session when needed. */
  readonly client: Client;

  private state: SessionState = { status: 'loading' };
  private tokens: SessionTokens | null = null;
  private renewal: Renewal | null = null;
  /** Changes with each session, but not when its tokens are renewed. */
  private opening = 0;
  /** Only the last check counts, so a slow answer cannot bring back an old profile. */
  private checks = 0;
  /** Nobody knows how the last request to delete the account ended. */
  private deletionUnconfirmed = false;
  private readonly listeners = new Set<() => void>();

  constructor(private readonly baseUrl: string) {
    this.client = createClient({ baseUrl, fetch: (input) => this.send(input as Request) });
  }

  readonly getState = (): SessionState => this.state;

  readonly subscribe = (listener: () => void): (() => void) => {
    this.listeners.add(listener);
    return () => this.listeners.delete(listener);
  };

  /** Reads the session of the phone. */
  async restore(): Promise<void> {
    let tokens = await tokenStore.load();
    if (tokens && tokens.server !== this.baseUrl) {
      // In development, the app can change from one server to another.
      tokens = null;
      await tokenStore.clear();
    }
    if (this.state.status === 'loading') {
      this.tokens = tokens;
      this.setState(tokens ? signedIn(tokens) : { status: 'signedOut', reason: null });
    }
  }

  /** Returns false if the response does not hold valid tokens. */
  async start(response: Tokens, requestedAt: number, demo: boolean): Promise<boolean> {
    const tokens = this.toSessionTokens(response, requestedAt, demo);
    if (!tokens) {
      return false;
    }
    this.opening += 1;
    this.tokens = tokens;
    await tokenStore.save(tokens);
    this.deletionUnconfirmed = false;
    this.setState(signedIn(tokens));
    return true;
  }

  /** Reads the profile, which also tells whether the session is still open. Without an answer, it stays. */
  async check(): Promise<void> {
    if (!this.tokens) {
      return;
    }
    const { opening } = this;
    const number = ++this.checks;
    const { deletionUnconfirmed } = this;
    this.update({ profileFailed: false });
    const result = await this.call((signal) => getMe({ client: this.client, signal }));
    if (this.isOpen(opening) && this.checks === number) {
      if (deletionUnconfirmed && result.kind === 'ok') {
        // The account still exists.
        this.deletionUnconfirmed = false;
      }
      this.update(
        result.kind === 'ok' ? { profile: result.data, demo: result.data.demo } : { profileFailed: true },
      );
    }
  }

  setNoticeOutdated(noticeOutdated: boolean): void {
    this.update({ noticeOutdated });
  }

  /** The old token keeps the old version, so accepting only ends with new tokens. It can be repeated. */
  async acceptNotice(version: string): Promise<AcceptResult> {
    const { opening } = this;
    const result = await this.call((signal) =>
      acceptPrivacyNotice({ client: this.client, body: { version }, signal }),
    );
    if (result.kind !== 'ok') {
      return result.kind === 'error' && result.status === 409 ? 'changed' : failureOf(result);
    }
    // One that left before the acceptance may bring the old version.
    await this.renewal?.result;
    const renewed = this.tokens && this.isOpen(opening) ? await this.renew(this.tokens) : null;
    if (!renewed || !this.isOpen(opening)) {
      return 'offline';
    }
    this.update({ noticeOutdated: false });
    void this.check();
    return 'accepted';
  }

  /** If the answer is lost, trying again tells whether the account still exists. */
  async deleteAccount(permission: string): Promise<DeleteResult> {
    const { opening } = this;
    if (this.tokens && this.expired(this.tokens) && !(await this.renew(this.tokens))) {
      // The request never left, so nothing was deleted by it.
      return 'offline';
    }
    const result = await this.call((signal) =>
      deleteMe({ client: this.client, headers: { 'Reauthentication-Permission': permission }, signal }),
    );
    if (this.opening !== opening) {
      return 'unavailable';
    }
    if (result.kind === 'ok') {
      // Even if another request noticed first that the session no longer works.
      await this.forget('deleted');
      return 'deleted';
    }
    if (result.kind === 'no-answer' || result.status >= 500) {
      this.deletionUnconfirmed = true;
      if (this.state.status === 'signedOut' && this.state.reason === 'ended') {
        this.setState({ status: 'signedOut', reason: 'maybeDeleted' });
      }
    } else if (result.status === 403) {
      this.deletionUnconfirmed = false;
      return 'permissionExpired';
    }
    return failureOf(result);
  }

  /** Signs out on the phone first, so it also works without network. */
  async signOut(): Promise<void> {
    const { tokens, renewal } = this;
    await this.forget(null);
    if (tokens) {
      void this.closeOnServer(tokens, renewal);
    }
  }

  private async closeOnServer(tokens: SessionTokens, renewal: Renewal | null): Promise<void> {
    // A renewal that was already on its way replaces the tokens, and the server only knows the new ones.
    let current = (await renewal?.result) ?? tokens;
    if (this.expired(current)) {
      current = (await this.requestRenewal(current)).tokens ?? current;
    }
    const { accessToken } = current;
    await callApi((signal) =>
      logout({
        client: createClient({ baseUrl: this.baseUrl }),
        headers: { Authorization: `Bearer ${accessToken}` },
        signal,
      }),
    );
  }

  private call<T>(operation: (signal: AbortSignal) => Promise<{ data?: T; response?: Response }>) {
    return callApi(operation, SESSION_TIMEOUT_MS);
  }

  private async send(request: Request): Promise<Response> {
    const { opening } = this;
    let tokens = this.tokens;
    if (tokens && this.expired(tokens)) {
      tokens = await this.renew(tokens);
    }
    if (!tokens || !this.isOpen(opening)) {
      throw new Error('There is no valid session');
    }
    const response = await fetch(authorized(request.clone(), tokens));
    // The notice may have been accepted in another device, and only a new token knows it.
    if (response.status !== 401 && !(await rejectsNotice(response))) {
      return response;
    }
    const renewed = this.isOpen(opening) ? await this.renew(tokens) : null;
    // Never repeats the request of one account with the tokens of the next one.
    if (!renewed || !this.isOpen(opening)) {
      return response;
    }
    const repeated = await fetch(authorized(request, renewed));
    if ((await rejectsNotice(repeated)) && this.isOpen(opening)) {
      this.update({ noticeOutdated: true });
    }
    return repeated;
  }

  private isOpen(opening: number): boolean {
    return this.tokens !== null && this.opening === opening;
  }

  /**
   * Trades the tokens for new ones, once: a second request with the same refresh token would look
   * like a theft and close the session.
   */
  private renew(used: SessionTokens): Promise<SessionTokens | null> {
    if (this.tokens && this.tokens !== used) {
      // Another request renewed them while this one was waiting for its answer.
      return Promise.resolve(this.tokens);
    }
    if (!this.tokens) {
      return Promise.resolve(null);
    }
    if (this.renewal?.from !== used) {
      const renewal: Renewal = {
        from: used,
        result: this.renewOnce(used).finally(() => {
          if (this.renewal === renewal) {
            this.renewal = null;
          }
        }),
      };
      this.renewal = renewal;
    }
    return this.renewal.result;
  }

  private async renewOnce(used: SessionTokens): Promise<SessionTokens | null> {
    const { tokens, rejected } = await this.requestRenewal(used);
    if (this.tokens !== used) {
      // The person signed out in the meantime. Only the closing on the server uses the result.
      return tokens;
    }
    if (tokens) {
      this.tokens = tokens;
      await tokenStore.save(tokens);
    } else if (rejected) {
      await this.forget(this.deletionUnconfirmed ? 'maybeDeleted' : 'ended');
    }
    return tokens;
  }

  private async requestRenewal(
    used: SessionTokens,
  ): Promise<{ tokens: SessionTokens | null; rejected: boolean }> {
    // Waits for a server that is asleep before spending the token, because a lost answer ends the session.
    if ((await checkHealth(this.baseUrl, new AbortController().signal)) !== 'available') {
      return { tokens: null, rejected: false };
    }
    const requestedAt = Date.now();
    const result = await callApi((signal) =>
      refreshSession({
        client: createClient({ baseUrl: this.baseUrl }),
        body: { refreshToken: used.refreshToken },
        signal,
      }),
    );
    return {
      tokens: result.kind === 'ok' ? this.toSessionTokens(result.data, requestedAt, used.demo) : null,
      rejected: result.kind === 'error' && result.status === 401,
    };
  }

  private toSessionTokens(tokens: Tokens, requestedAt: number, demo: boolean): SessionTokens | null {
    const { accessToken, refreshToken, expiresIn } = tokens;
    return accessToken && REFRESH_TOKEN.test(refreshToken ?? '') && expiresIn > 0
      ? { accessToken, refreshToken, expiresAt: requestedAt + expiresIn * 1000, server: this.baseUrl, demo }
      : null;
  }

  private expired({ expiresAt }: SessionTokens): boolean {
    return Date.now() >= expiresAt - EXPIRY_MARGIN_MS;
  }

  private async forget(reason: SignedOutReason): Promise<void> {
    this.tokens = null;
    await tokenStore.clear();
    if (!this.tokens) {
      this.setState({ status: 'signedOut', reason });
    }
  }

  private update(change: Partial<Omit<SignedIn, 'status'>>): void {
    if (this.state.status === 'signedIn') {
      this.setState({ ...this.state, ...change });
    }
  }

  private setState(state: SessionState): void {
    this.state = state;
    this.listeners.forEach((listener) => listener());
  }
}

function signedIn({ demo }: SessionTokens): SignedIn {
  return { status: 'signedIn', demo, profile: null, profileFailed: false, noticeOutdated: false };
}

function failureOf(result: ApiResult<unknown>): 'offline' | 'unavailable' {
  return result.kind === 'no-answer' ? 'offline' : 'unavailable';
}

/** Leaves the body for whoever reads the response afterwards. */
async function rejectsNotice(response: Response): Promise<boolean> {
  if (response.status !== 403) {
    return false;
  }
  try {
    return ((await response.clone().json()) as { type?: unknown }).type === NOTICE_OUTDATED;
  } catch {
    return false;
  }
}

function authorized(request: Request, { accessToken }: SessionTokens): Request {
  request.headers.set('Authorization', `Bearer ${accessToken}`);
  return request;
}
