import { act, renderRouter, screen, fireEvent } from 'expo-router/testing-library';
import { useFonts } from 'expo-font';
import { Alert, AppState } from 'react-native';

import { getBaseUrl } from './api/baseUrl';
import { identity } from './identity';
import { redirectSystemPath } from './app/+native-intent';
import * as keychain from '../__mocks__/expo-secure-store';
import {
  BASE_URL,
  REFRESH_1,
  delayed,
  fakeServer,
  json,
  noAnswer,
  problem,
} from './testing/fakeServer';
import { HOME } from './testing/app';

jest.mock('expo-font');
jest.mock('./api/baseUrl');

const NOTICE = 'GET /api/v1/privacy-notice';
const EXCHANGE = 'POST /api/v1/auth/exchange';
const ME = 'GET /api/v1/me';
const HEALTH = 'GET /actuator/health';
const CODE = 'c'.repeat(43);

const notice = (version = '1') => json({ version, content: `# Aviso de privacidad\n\nVersión ${version}\n\n## Datos\n\n- **Correo:** el tuyo.` });
const profile = json({
  name: 'Persona Inventada',
  email: 'persona_inventada@gmail.com',
  privacyNotice: { version: '1', acceptedAt: '2027-01-04T18:00:00Z' },
});

const open = (initialUrl = '/') => renderRouter('src/app', { initialUrl });
const openNotice = async () => fireEvent.press(await screen.findByRole('link', { name: 'Aviso de privacidad' }));
const press = async (name: string) => fireEvent.press(await screen.findByRole('button', { name }));
const storeSession = (expiresAt = Date.now() + 900_000) =>
  keychain.items.set('session', JSON.stringify({ accessToken: 'access-1', refreshToken: REFRESH_1, expiresAt, server: BASE_URL }));

describe('app', () => {
  beforeEach(() => {
    keychain.items.clear();
    jest.clearAllMocks();
    jest.mocked(useFonts).mockReturnValue([true, null]);
    jest.mocked(getBaseUrl).mockReturnValue(BASE_URL);
  });
  afterEach(() => jest.restoreAllMocks());

  describe('start', () => {
    it('waits for the fonts, but opens without them if they fail', async () => {
      fakeServer({ [NOTICE]: [notice()] });
      jest.mocked(useFonts).mockReturnValue([false, null]);
      await open();
      expect(screen.queryByText(identity.name)).toBeNull();

      jest.mocked(useFonts).mockReturnValue([false, new Error('font')]);
      await open();
      expect(await screen.findByText(identity.name)).toBeTruthy();
    });

    it('presents the app to whoever has no session', async () => {
      fakeServer({ [NOTICE]: [notice()] });
      await open();

      expect(await screen.findByRole('header', { name: identity.name })).toBeTruthy();
      for (const text of [identity.summary, ...identity.features.flatMap(({ title, detail }) => [title, detail])]) {
        expect(screen.getByText(text)).toBeTruthy();
      }
    });

    it('explains a missing address without sending requests', async () => {
      const { sent } = fakeServer({});
      jest.mocked(getBaseUrl).mockReturnValue(null);
      await open();

      expect(await screen.findByText('Falta configurar el servidor')).toBeTruthy();
      expect(sent).toHaveLength(0);
    });

    it('goes to the welcome screen without a session, also from the address of another one', async () => {
      fakeServer({ [NOTICE]: [notice()] });
      await open('/settings');

      expect(await screen.findByText(identity.name)).toBeTruthy();
      expect(screen.queryByText('Ajustes')).toBeNull();
      expect(screen).toHavePathname('/welcome');
    });

    it('goes to Inicio with a session, also from the welcome address', async () => {
      fakeServer({ [ME]: [profile], [NOTICE]: [notice()] });
      storeSession();
      await open('/welcome');

      expect(await screen.findByText(HOME)).toBeTruthy();
      expect(screen.queryByText('Continuar con Google')).toBeNull();
    });
  });

  describe('session', () => {
    it('returns to the welcome screen and explains why when the server ends it', async () => {
      fakeServer({ [NOTICE]: [notice()], [ME]: [problem(401)], 'POST /api/v1/auth/refresh': [problem(401)] });
      storeSession();
      await open();

      expect(await screen.findByText(/Tu sesión terminó/)).toBeTruthy();
      expect(keychain.items.size).toBe(0);
    });

    it('checks the session when the person comes back to the app', async () => {
      const listen = jest.spyOn(AppState, 'addEventListener');
      const server = fakeServer({ [NOTICE]: [notice()], [ME]: [profile] });
      storeSession();
      await open();
      await screen.findByText(HOME);
      server.answer(ME, problem(401));
      server.answer('POST /api/v1/auth/refresh', problem(401));
      const changes = listen.mock.calls.filter(([type]) => type === 'change').map(([, listener]) => listener);
      await act(async () => changes.forEach((listener) => listener('active')));

      expect(await screen.findByText(/Tu sesión terminó/)).toBeTruthy();
    });

    it('names the tabs in Spanish for VoiceOver', async () => {
      fakeServer({ [ME]: [profile], [NOTICE]: [notice()] });
      storeSession();
      await open();

      expect(await screen.findByLabelText('Inicio, pestaña 1 de 2')).toBeTruthy();
      expect(screen.getByLabelText('Ajustes, pestaña 2 de 2')).toBeTruthy();
    });

    it('stays open without network', async () => {
      const { to } = fakeServer({ [HEALTH]: [noAnswer], [ME]: [noAnswer] });
      storeSession(0);
      await open();

      expect(await screen.findByText(HOME)).toBeTruthy();
      expect(to(HEALTH)).toHaveLength(1);
      expect(keychain.items.get('session')).toContain(REFRESH_1);
    });

    it('signs out from Ajustes, after asking', async () => {
      fakeServer({ [NOTICE]: [notice()], [ME]: [profile], 'POST /api/v1/auth/logout': [noAnswer] });
      const alert = jest.spyOn(Alert, 'alert').mockImplementation(() => {});
      storeSession();
      await open();
      await fireEvent.press(await screen.findByText('Ajustes'));
      await press('Cerrar sesión');
      expect(keychain.items.size).toBe(1);

      const confirm = alert.mock.calls[0]![2]!.find(({ style }) => style === 'destructive')!;
      await act(async () => confirm.onPress?.());
      expect(await screen.findByText(identity.name)).toBeTruthy();
      expect(screen.queryByText(/Tu sesión terminó/)).toBeNull();
      expect(keychain.items.size).toBe(0);
    });
  });

  describe('privacy notice', () => {
    it('opens without a session and returns', async () => {
      fakeServer({ [NOTICE]: [notice()] });
      await open();
      await openNotice();
      expect(await screen.findByText('Versión 1')).toBeTruthy();
      expect(screen).toHavePathname('/privacy-notice');

      await press('Regresar');
      expect(screen).toHavePathname('/welcome');
    });

    it('explains a failure and recovers', async () => {
      const server = fakeServer({ [NOTICE]: [problem(500), problem(500), notice()] });
      await open();
      await openNotice();
      expect(await screen.findByText('Servidor no disponible')).toBeTruthy();

      await press('Reintentar');
      expect(await screen.findByText('Versión 1')).toBeTruthy();
      expect(server.to(NOTICE)).toHaveLength(3);
    });

    it('explains a slow start', async () => {
      jest.useFakeTimers();
      try {
        fakeServer({ [HEALTH]: [delayed().answer] });
        await open();
        await openNotice();
        expect(await screen.findByText('Conectando con el servidor…')).toBeTruthy();
        await act(async () => jest.advanceTimersByTime(5_000));

        expect(screen.getByText('El servidor está iniciando…')).toBeTruthy();
        expect(screen.getByLabelText('Cargando')).toBeTruthy();
      } finally {
        jest.useRealTimers();
      }
    });
  });

  describe('links from outside', () => {
    it.each([
      `exp://192.0.2.10:8081/--/auth?code=${CODE}&state=${'s'.repeat(43)}`,
      'exp://192.0.2.10:8081/--/settings',
      'starter://privacy-notice?x=1',
    ])('%s only opens the app at its start', (path) => {
      expect((redirectSystemPath as (options: object) => string)({ path, initial: true })).toBe('/');
    });

    it('never signs in with the address of the login', async () => {
      const { to } = fakeServer({ [NOTICE]: [notice()] });
      await open(`/auth?code=${CODE}&state=${'s'.repeat(43)}`);

      expect(to(EXCHANGE)).toHaveLength(0);
      expect(keychain.items.size).toBe(0);
    });
  });
});
