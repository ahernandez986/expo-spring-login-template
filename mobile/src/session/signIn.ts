import * as Linking from 'expo-linking';
import * as WebBrowser from 'expo-web-browser';

import { callApi, type ApiResult } from '../api/callApi';
import { exchangeLoginCode, startDemo, type StartGoogleLoginData, type Tokens } from '../api/generated';
import { createClient } from '../api/generated/client';
import { deviceName } from './deviceName';
import { challengeOf, randomValue } from './pkce';

export type SignInFailure =
  | { reason: 'offline' | 'unavailable' | 'unauthorized' | 'expired' | 'failed' }
  | { reason: 'cancelled' }
  | { reason: 'tooMany' | 'demoFull'; /** Seconds. */ wait: number | null };

export type SignInResult = { tokens: Tokens; requestedAt: number } | SignInFailure;

const LOGIN_CODE = /^[A-Za-z0-9_-]{43}$/;
const SECONDS = /^[1-9][0-9]{0,4}$/;

/** The code of a successful return, or why there is none. It trusts nothing that comes in the address. */
export function readReturn(
  url: string,
  redirectUri: string,
  state: string,
): { code: string } | { reason: 'unauthorized' | 'cancelled' | 'failed' } | { reason: 'tooMany'; wait: number | null } {
  if (!url.startsWith(`${redirectUri}?`)) {
    return { reason: 'failed' };
  }
  const values = new URLSearchParams(url.slice(redirectUri.length + 1).split('#')[0]);
  if (values.get('state') !== state) {
    return { reason: 'failed' };
  }
  const code = values.get('code');
  if (code && LOGIN_CODE.test(code)) {
    return { code };
  }
  switch (values.get('error')) {
    case 'unauthorized_account':
      return { reason: 'unauthorized' };
    case 'cancelled':
      return { reason: 'cancelled' };
    case 'too_many_attempts': {
      const seconds = values.get('retry_after') ?? '';
      return { reason: 'tooMany', wait: SECONDS.test(seconds) ? Number(seconds) : null };
    }
    default:
      return { reason: 'failed' };
  }
}

/** Opens Google in the browser. The server must be awake: the code that comes back lasts 60 seconds. */
export async function signInWithGoogle(
  baseUrl: string,
  privacyNoticeVersion: string,
  onReturn: () => void,
): Promise<SignInResult> {
  const redirectUri = Linking.createURL('auth');
  const [state, codeVerifier] = await Promise.all([randomValue(), randomValue()]);
  const client = createClient({ baseUrl });
  const address = client.buildUrl<StartGoogleLoginData>({
    baseUrl,
    url: '/api/v1/auth/google/start',
    query: {
      redirect_uri: redirectUri,
      state,
      code_challenge: await challengeOf(codeVerifier),
      code_challenge_method: 'S256',
      privacy_notice_version: privacyNoticeVersion,
    },
  });

  const result = await WebBrowser.openAuthSessionAsync(address, redirectUri);
  if (result.type !== 'success') {
    return { reason: 'cancelled' };
  }
  const returned = readReturn(result.url, redirectUri, state);
  if (!('code' in returned)) {
    return returned;
  }
  onReturn();
  const requestedAt = Date.now();
  const exchange = await callApi((signal) =>
    exchangeLoginCode({
      client,
      body: { code: returned.code, codeVerifier, deviceName: deviceName() },
      signal,
    }),
  );
  if (exchange.kind === 'error' && exchange.status === 400) {
    return { reason: 'expired' };
  }
  return toResult(exchange, requestedAt);
}

/** Creates a demo that lasts 24 hours. */
export async function signInToDemo(baseUrl: string): Promise<SignInResult> {
  const requestedAt = Date.now();
  const demo = await callApi((signal) =>
    startDemo({ client: createClient({ baseUrl }), body: { deviceName: deviceName() }, signal }),
  );
  if (demo.kind === 'error' && demo.status === 503 && demo.retryAfter) {
    return { reason: 'demoFull', wait: demo.retryAfter };
  }
  return toResult(demo, requestedAt);
}

function toResult(result: ApiResult<Tokens>, requestedAt: number): SignInResult {
  if (result.kind === 'ok') {
    return { tokens: result.data, requestedAt };
  }
  if (result.kind === 'no-answer') {
    return { reason: 'offline' };
  }
  return result.status === 429 ? { reason: 'tooMany', wait: result.retryAfter } : { reason: 'unavailable' };
}
