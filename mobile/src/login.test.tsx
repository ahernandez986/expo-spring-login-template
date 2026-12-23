import { createHash } from 'node:crypto';

import { act, renderRouter, screen, fireEvent } from 'expo-router/testing-library';
import { useFonts } from 'expo-font';
import * as WebBrowser from 'expo-web-browser';

import { getBaseUrl } from './api/baseUrl';
import { identity } from './identity';
import * as keychain from '../__mocks__/expo-secure-store';
import {
  BASE_URL,
  REFRESH_1,
  delayed,
  fakeServer,
  json,
  noAnswer,
  problem,
  tokens,
} from './testing/fakeServer';
import { HOME } from './testing/app';

jest.mock('expo-font');
jest.mock('./api/baseUrl');

const NOTICE = 'GET /api/v1/privacy-notice';
const EXCHANGE = 'POST /api/v1/auth/exchange';
const DEMO = 'POST /api/v1/auth/demo';
const ME = 'GET /api/v1/me';
const HEALTH = 'GET /actuator/health';
const CODE = 'c'.repeat(43);
/** What the router uses instead of exp:// in tests. */
const RETURN = 'yourscheme://auth';

const notice = (version = '1') => json({ version, content: `# Aviso de privacidad\n\nVersión ${version}\n\n## Datos\n\n- **Correo:** el tuyo.` });
const profile = (version = '1') => json({ demo: false, name: 'Mariana Ejemplo', email: 'mariana@example.com', privacyNotice: { version, acceptedAt: '2027-01-04T18:00:00Z' } });
const demoProfile = json({ demo: true, demoEndsAt: '2027-01-05T18:00:00Z' });
const signedInAnswer = json(tokens('access-1', REFRESH_1));

const openBrowser = jest.mocked(WebBrowser.openAuthSessionAsync);

/** Google sends the browser back with these values. By default, the state is the one of the app. */
function googleReturns(values: Record<string, string>, address = RETURN) {
  openBrowser.mockImplementation(async (url) => {
    const state = new URL(url).searchParams.get('state')!;
    return { type: 'success', url: `${address}?${new URLSearchParams({ state, ...values }).toString()}` };
  });
}

const open = (initialUrl = '/') => renderRouter('src/app', { initialUrl });
const press = async (name: string) => fireEvent.press(await screen.findByRole('button', { name }));

describe('sign in', () => {
  beforeEach(() => {
    keychain.items.clear();
    jest.clearAllMocks();
    jest.mocked(useFonts).mockReturnValue([true, null]);
    jest.mocked(getBaseUrl).mockReturnValue(BASE_URL);
  });
  afterEach(() => jest.restoreAllMocks());

  describe('login with Google', () => {
    it('sends PKCE, the state and the notice that it showed, and exchanges the code', async () => {
      const { sent, to } = fakeServer({ [NOTICE]: [notice('1')], [EXCHANGE]: [signedInAnswer], [ME]: [profile()] });
      googleReturns({ code: CODE });
      await open();
      expect(await screen.findByText('Al continuar con Google aceptas el')).toBeTruthy();
      await press('Continuar con Google');
      expect(await screen.findByText(HOME)).toBeTruthy();

      const [address, redirect] = openBrowser.mock.calls[0]!;
      const { origin, pathname, searchParams } = new URL(address);
      const { codeVerifier } = to(EXCHANGE)[0]!.body as { codeVerifier: string };
      const state = searchParams.get('state');
      expect(state).toMatch(/^[A-Za-z0-9_-]{43}$/);
      expect(codeVerifier).not.toBe(state);
      expect(origin + pathname).toBe(`${BASE_URL}/api/v1/auth/google/start`);
      expect(Object.fromEntries(searchParams)).toEqual({
        redirect_uri: RETURN,
        state,
        code_challenge: createHash('sha256').update(codeVerifier).digest('base64url'),
        code_challenge_method: 'S256',
        privacy_notice_version: '1',
      });
      expect(redirect).toBe(RETURN);
      expect(sent.slice(0, 5).map(({ route }) => route)).toEqual([HEALTH, NOTICE, HEALTH, NOTICE, EXCHANGE]);
      expect(to(EXCHANGE)[0]?.body).toEqual({ code: CODE, codeVerifier, deviceName: 'iPhone 15' });
      expect(keychain.items.get('session')).toContain(REFRESH_1);
    });

    it('shows a notice that just changed before accepting it', async () => {
      fakeServer({ [NOTICE]: [notice('1'), notice('2')], [EXCHANGE]: [signedInAnswer], [ME]: [profile('2')] });
      googleReturns({ code: CODE });
      await open();
      await screen.findByText(identity.name);
      await act(async () => {});
      await press('Continuar con Google');
      expect(await screen.findByText(/El aviso de privacidad cambió/)).toBeTruthy();
      expect(openBrowser).not.toHaveBeenCalled();

      await press('Continuar con Google');
      expect(await screen.findByText(HOME)).toBeTruthy();
      expect(new URL(openBrowser.mock.calls[0]![0]).searchParams.get('privacy_notice_version')).toBe('2');
    });

    it('can be cancelled while the server wakes up', async () => {
      const health = delayed();
      const server = fakeServer({ [NOTICE]: [notice()] });
      await open();
      await screen.findByText(identity.name);
      await act(async () => {});
      server.answer(HEALTH, health.answer);
      await press('Continuar con Google');
      await press('Cancelar');
      expect(await screen.findByText(identity.name)).toBeTruthy();
      await act(async () => health.send(json({ status: 'UP', groups: [] })));

      expect(openBrowser).not.toHaveBeenCalled();
      expect(screen.getByText(identity.name)).toBeTruthy();
    });

    it('wakes up the server before opening the browser', async () => {
      const health = delayed();
      const server = fakeServer({ [NOTICE]: [notice()], [EXCHANGE]: [signedInAnswer], [ME]: [profile()] });
      googleReturns({ code: CODE });
      await open();
      await screen.findByText(identity.name);
      server.answer(HEALTH, health.answer);
      await press('Continuar con Google');
      expect(screen.getByText('Conectando con el servidor…')).toBeTruthy();
      expect(openBrowser).not.toHaveBeenCalled();

      await act(async () => health.send(json({ status: 'UP', groups: [] })));
      expect(await screen.findByText(HOME)).toBeTruthy();
      expect(openBrowser).toHaveBeenCalledTimes(1);
    });

    it.each([
      ['another state', { code: CODE, state: 's'.repeat(43) }, RETURN],
      ['another address', { code: CODE }, 'yourscheme://other'],
      ['an address that only starts the same', { code: CODE }, `${RETURN}.example.com`],
      ['a code with another format', { code: 'short' }, RETURN],
      ['a failure of the server', { error: 'failed' }, RETURN],
      ['an unknown error', { error: 'something' }, RETURN],
    ])('does not exchange anything with %s', async (_, values, address) => {
      const { to } = fakeServer({ [NOTICE]: [notice()] });
      googleReturns(values, address);
      await open();
      await press('Continuar con Google');

      expect(await screen.findByText('No pudimos iniciar tu sesión')).toBeTruthy();
      expect(to(EXCHANGE)).toHaveLength(0);
      expect(keychain.items.size).toBe(0);
    });

    it('offers the demo to an account that is not authorized', async () => {
      const { to } = fakeServer({ [NOTICE]: [notice()], [DEMO]: [signedInAnswer], [ME]: [demoProfile] });
      googleReturns({ error: 'unauthorized_account' });
      await open();
      await press('Continuar con Google');
      expect(await screen.findByText('Esta cuenta no tiene acceso')).toBeTruthy();
      expect(screen.queryByRole('button', { name: 'Reintentar' })).toBeNull();

      await press('Probar demo sin cuenta');
      expect(await screen.findByText(HOME)).toBeTruthy();
      expect(to(DEMO)[0]?.body).toEqual({ deviceName: 'iPhone 15' });
    });

    it.each([
      ['90', /espera 2 minutos/],
      ['soon', /espera unos minutos/],
      ['', /espera unos minutos/],
      ['-90', /espera unos minutos/],
      ['1e9', /espera unos minutos/],
    ])('explains too many attempts with a wait of "%s"', async (seconds, detail) => {
      const { to } = fakeServer({ [NOTICE]: [notice()] });
      googleReturns({ error: 'too_many_attempts', retry_after: seconds });
      await open();
      await press('Continuar con Google');

      expect(await screen.findByText('Demasiados intentos')).toBeTruthy();
      expect(screen.getByText(detail)).toBeTruthy();
      expect(screen.queryByRole('button', { name: 'Reintentar' })).toBeNull();
      expect(to(EXCHANGE)).toHaveLength(0);
    });

    it('explains an expired code and starts again with new values', async () => {
      fakeServer({ [NOTICE]: [notice()], [EXCHANGE]: [problem(400), signedInAnswer], [ME]: [profile()] });
      googleReturns({ code: CODE });
      await open();
      await press('Continuar con Google');
      expect(await screen.findByText('El inicio de sesión venció')).toBeTruthy();

      await press('Reintentar');
      expect(await screen.findByText(HOME)).toBeTruthy();
      const states = openBrowser.mock.calls.map(([url]) => new URL(url).searchParams.get('state'));
      expect(new Set(states).size).toBe(2);
    });

    it.each([
      ['closes the browser', () => openBrowser.mockResolvedValue({ type: 'cancel' as WebBrowser.WebBrowserResultType })],
      ['cancels in Google', () => googleReturns({ error: 'cancelled' })],
    ])('returns to the welcome screen if the person %s', async (_, prepare) => {
      fakeServer({ [NOTICE]: [notice()] });
      prepare();
      await open();
      await press('Continuar con Google');

      expect(await screen.findByText(/No terminaste de entrar con Google/)).toBeTruthy();
      expect(screen.getByRole('button', { name: 'Continuar con Google' })).toBeTruthy();
    });

    it('does not start two logins at once', async () => {
      fakeServer({ [NOTICE]: [notice()], [EXCHANGE]: [signedInAnswer], [ME]: [profile()] });
      googleReturns({ code: CODE });
      await open();
      const button = await screen.findByRole('button', { name: 'Continuar con Google' });
      await act(async () => {
        void fireEvent.press(button);
        void fireEvent.press(button);
      });
      await screen.findByText(HOME);

      expect(openBrowser).toHaveBeenCalledTimes(1);
    });

    it('explains that there is no network and recovers', async () => {
      const server = fakeServer({ [HEALTH]: [noAnswer], [NOTICE]: [notice()], [EXCHANGE]: [signedInAnswer], [ME]: [profile()] });
      googleReturns({ code: CODE });
      await open();
      await press('Continuar con Google');
      expect(await screen.findByText('Sin conexión con el servidor')).toBeTruthy();
      expect(openBrowser).not.toHaveBeenCalled();

      server.answer(HEALTH, json({ status: 'UP', groups: [] }));
      await press('Reintentar');
      expect(await screen.findByText(HOME)).toBeTruthy();
    });

    it('explains that the exchange got no answer', async () => {
      fakeServer({ [NOTICE]: [notice()], [EXCHANGE]: [noAnswer] });
      googleReturns({ code: CODE });
      await open();
      await press('Continuar con Google');

      expect(await screen.findByText('Sin conexión con el servidor')).toBeTruthy();
    });
  });

  describe('demo', () => {
    it.each([
      [429, 'Demasiados intentos', '90', /espera 2 minutos/],
      [503, 'El demo está lleno', '80000', /en 23 horas/],
    ])('explains a %i with the time to wait', async (status, title, seconds, detail) => {
      fakeServer({ [NOTICE]: [notice()], [DEMO]: [problem(status, { 'Retry-After': seconds })] });
      await open();
      await press('Probar demo sin cuenta');

      expect(await screen.findByText(title)).toBeTruthy();
      expect(screen.getByText(detail)).toBeTruthy();
      expect(screen.queryByRole('button', { name: 'Reintentar' })).toBeNull();
      await press('Volver al inicio');
      expect(await screen.findByText(identity.name)).toBeTruthy();
    });

    it('never opens the browser', async () => {
      fakeServer({ [NOTICE]: [notice()], [DEMO]: [signedInAnswer], [ME]: [demoProfile] });
      await open();
      await press('Probar demo sin cuenta');

      expect(await screen.findByText(HOME)).toBeTruthy();
      expect(openBrowser).not.toHaveBeenCalled();
    });
  });
});
