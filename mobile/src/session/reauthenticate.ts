import * as Linking from 'expo-linking';
import * as WebBrowser from 'expo-web-browser';

import { callApi, type ApiResult } from '../api/callApi';
import { exchangeReauthenticationCode, requestReauthentication } from '../api/generated';
import { challengeOf, randomValue } from './pkce';
import { SESSION_TIMEOUT_MS, type Session } from './session';
import { readReturn } from './signIn';

/** `unauthorized` means another Google account. */
export type ReauthenticationFailure =
  | { reason: 'offline' | 'unavailable' | 'unauthorized' | 'expired' | 'failed' | 'cancelled' }
  | { reason: 'tooMany'; /** Seconds. */ wait: number | null };

/** The permission lives only in memory, and works once. */
export type ReauthenticationResult = { permission: string; expiresAt: number } | ReauthenticationFailure;

interface Steps {
  /** Returns false if the person already left, so the browser does not open. */
  onBrowser: () => boolean;
  onReturn: () => void;
}

const START_PATH = /^\/api\/v1\/auth\/reauth\/start\?request_id=[A-Za-z0-9_-]{43}$/;
const PERMISSION = /^[A-Za-z0-9_-]{43}$/;

/** Asks for the Google password again, in a browser session that shares nothing with Safari (ADR 0006). */
export async function reauthenticate(
  baseUrl: string,
  session: Session,
  { onBrowser, onReturn }: Steps,
): Promise<ReauthenticationResult> {
  const redirectUri = Linking.createURL('auth');
  const [state, codeVerifier] = await Promise.all([randomValue(), randomValue()]);
  const codeChallenge = await challengeOf(codeVerifier);
  const started = await callApi(
    (signal) =>
      requestReauthentication({
        client: session.client,
        body: { redirectUri, state, codeChallenge, codeChallengeMethod: 'S256' },
        signal,
      }),
    SESSION_TIMEOUT_MS,
  );
  if (started.kind !== 'ok') {
    return failureOf(started);
  }
  // Only opens the address of the API that the app already uses.
  if (!START_PATH.test(started.data.startPath)) {
    return { reason: 'failed' };
  }
  if (!onBrowser()) {
    return { reason: 'cancelled' };
  }

  const result = await WebBrowser.openAuthSessionAsync(baseUrl + started.data.startPath, redirectUri, {
    preferEphemeralSession: true,
  });
  if (result.type !== 'success') {
    return { reason: 'cancelled' };
  }
  const returned = readReturn(result.url, redirectUri, state);
  if (!('code' in returned)) {
    return returned;
  }
  onReturn();
  const requestedAt = Date.now();
  const exchange = await callApi(
    (signal) =>
      exchangeReauthenticationCode({
        client: session.client,
        body: { code: returned.code, codeVerifier },
        signal,
      }),
    SESSION_TIMEOUT_MS,
  );
  if (exchange.kind !== 'ok') {
    return exchange.kind === 'error' && exchange.status === 400 ? { reason: 'expired' } : failureOf(exchange);
  }
  const { permission, expiresIn } = exchange.data;
  return PERMISSION.test(permission ?? '') && expiresIn > 0
    ? { permission, expiresAt: requestedAt + expiresIn * 1000 }
    : { reason: 'failed' };
}

function failureOf(result: Exclude<ApiResult<unknown>, { kind: 'ok' }>): ReauthenticationFailure {
  if (result.kind === 'no-answer') {
    return { reason: 'offline' };
  }
  return result.status === 429 ? { reason: 'tooMany', wait: result.retryAfter } : { reason: 'unavailable' };
}
