import { act, fireEvent, renderRouter, screen } from 'expo-router/testing-library';
import { router, type Href } from 'expo-router';
import * as WebBrowser from 'expo-web-browser';
import { Alert } from 'react-native';

import * as keychain from '../../__mocks__/expo-secure-store';
import { BASE_URL, REFRESH_1, json } from './fakeServer';

export const ROUTES = {
  notice: 'GET /api/v1/privacy-notice',
  accept: 'POST /api/v1/me/privacy-acceptance',
  me: 'GET /api/v1/me',
  deleteMe: 'DELETE /api/v1/me',
  refresh: 'POST /api/v1/auth/refresh',
  logout: 'POST /api/v1/auth/logout',
  sessions: 'GET /api/v1/sessions',
  revokeOthers: 'POST /api/v1/sessions/revoke-others',
  events: 'GET /api/v1/security-events',
  reauth: 'POST /api/v1/auth/reauth',
  reauthExchange: 'POST /api/v1/auth/reauth/exchange',
} as const;

/** Only Inicio shows it. */
export const HOME = 'Aún no hay nada aquí';

/** What the router uses instead of exp:// in tests. */
export const RETURN = 'yourscheme://auth';

export const noContent = () => new Response(null, { status: 204 });

export const notice = (version = '1') =>
  json({ version, content: `# Aviso de privacidad\n\nVersión ${version}\n\n## Datos\n\n- **Correo:** el tuyo.` });

/** Null if the person never accepted a version. */
export const profile = (version: string | null = '1') =>
  json({
    demo: false,
    name: 'Mariana Ejemplo',
    email: 'mariana@example.com',
    ...(version && { privacyNotice: { version, acceptedAt: '2027-01-04T18:00:00Z' } }),
  });

export const demoProfile = json({ demo: true, demoEndsAt: '2026-12-24T13:30:00Z' });

/** The app always starts in Inicio, and goes to the other screens from there. */
export async function open(path?: Href) {
  await renderRouter('src/app', { initialUrl: '/' });
  if (path) {
    await screen.findByText(HOME);
    await act(async () => router.push(path));
  }
}

export const press = async (name: string | RegExp) =>
  fireEvent.press(await screen.findByRole('button', { name }));

export const storeSession = ({ demo = false, expiresAt = Date.now() + 900_000 } = {}) =>
  keychain.items.set(
    'session',
    JSON.stringify({ accessToken: 'access-1', refreshToken: REFRESH_1, expiresAt, server: BASE_URL, demo }),
  );

/** Presses a button of the last alert, which the tests must have replaced. */
export async function chooseInAlert(name: string) {
  const buttons = jest.mocked(Alert.alert).mock.calls.at(-1)![2]!;
  const button = buttons.find(({ text }) => text === name);
  if (!button) {
    throw new Error(`The alert has no button ${name}`);
  }
  await act(async () => button.onPress?.());
}

/** Google sends the browser back with these values. By default, the state is the one that the app sent. */
export function googleReturns(sentState: () => string, values: Record<string, string>, address = RETURN) {
  jest.mocked(WebBrowser.openAuthSessionAsync).mockImplementation(async () => ({
    type: 'success',
    url: `${address}?${new URLSearchParams({ state: sentState(), ...values }).toString()}`,
  }));
}
