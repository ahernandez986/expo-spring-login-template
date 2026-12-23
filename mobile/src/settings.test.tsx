import { act, fireEvent, screen } from 'expo-router/testing-library';
import { useFonts } from 'expo-font';
import { Alert } from 'react-native';

import * as keychain from '../__mocks__/expo-secure-store';
import { getBaseUrl } from './api/baseUrl';
import { identity } from './identity';
import {
  HOME,
  ROUTES,
  chooseInAlert,
  demoProfile,
  noContent,
  notice,
  open,
  press,
  profile,
  storeSession,
} from './testing/app';
import { BASE_URL, delayed, fakeServer, noAnswer, problem } from './testing/fakeServer';

jest.mock('expo-font');
jest.mock('./api/baseUrl');
jest.mock('./settings/appVersion', () => ({ appVersion: () => '1.2.3' }));

const DEMO_BANNER = 'Tu cuenta de prueba deja de funcionar a las 24 horas.';

describe('settings', () => {
  beforeEach(() => {
    keychain.items.clear();
    jest.clearAllMocks();
    jest.mocked(useFonts).mockReturnValue([true, null]);
    jest.mocked(getBaseUrl).mockReturnValue(BASE_URL);
    jest.spyOn(Alert, 'alert').mockImplementation(() => {});
  });
  afterEach(() => jest.restoreAllMocks());

  it('shows the name, the email, the accepted notice and the version of the app', async () => {
    fakeServer({ [ROUTES.me]: [profile()], [ROUTES.notice]: [notice()] });
    storeSession();
    await open('/settings');

    expect(await screen.findByText('Mariana Ejemplo')).toBeTruthy();
    expect(screen.getByText('mariana@example.com')).toBeTruthy();
    expect(screen.getByText('Versión 1 · aceptado el 4 ene 2027')).toBeTruthy();
    expect(screen.getByText(`${identity.name} · versión 1.2.3`)).toBeTruthy();
    expect(screen.queryByText('Modo demo')).toBeNull();
  });

  it('never stores the profile in the phone', async () => {
    fakeServer({ [ROUTES.me]: [profile()], [ROUTES.notice]: [notice()] });
    storeSession();
    await open('/settings');
    await screen.findByText('Mariana Ejemplo');

    expect([...keychain.items.values()].join()).not.toMatch(/Mariana|mariana/);
  });

  it('explains that the profile did not load and recovers', async () => {
    const server = fakeServer({ [ROUTES.me]: [noAnswer], [ROUTES.notice]: [notice()] });
    storeSession();
    await open('/settings');
    expect(await screen.findByText('No pudimos cargar tus datos.')).toBeTruthy();
    expect(screen.getByRole('button', { name: 'Cerrar sesión' })).toBeTruthy();

    server.answer(ROUTES.me, profile());
    await press('Reintentar');
    expect(await screen.findByText('Mariana Ejemplo')).toBeTruthy();
  });

  it('opens the notice and returns', async () => {
    fakeServer({ [ROUTES.me]: [profile()], [ROUTES.notice]: [notice()] });
    storeSession();
    await open('/settings');
    await press(/^Aviso de privacidad/);
    expect(await screen.findByText('Versión 1')).toBeTruthy();

    await press('Regresar');
    expect(screen).toHavePathname('/settings');
  });

  describe('demo', () => {
    it('shows the banner without network and before the profile arrives', async () => {
      const me = delayed();
      fakeServer({ [ROUTES.me]: [me.answer] });
      storeSession({ demo: true });
      await open();
      expect(await screen.findByText(DEMO_BANNER)).toBeTruthy();

      await act(async () => me.send(problem(503)));
      expect(screen.getByText(DEMO_BANNER)).toBeTruthy();
    });

    it('shows it in every screen, with its own profile and without a notice or an account to delete', async () => {
      fakeServer({
        [ROUTES.me]: [demoProfile],
        [ROUTES.notice]: [notice()],
        [ROUTES.sessions]: [() => new Response('{"sessions":[]}', { headers: { 'Content-Type': 'application/json' } })],
        [ROUTES.events]: [() => new Response('{"events":[]}', { headers: { 'Content-Type': 'application/json' } })],
      });
      storeSession({ demo: true });
      await open('/settings');
      expect(await screen.findByText('Termina el 24 dic a las 7:30')).toBeTruthy();
      expect(screen.getAllByText('Modo demo')).toHaveLength(2);
      expect(screen.queryByText(/aceptado/)).toBeNull();
      expect(screen.queryByText(/borrar tu cuenta/)).toBeNull();

      await press(/^Seguridad/);
      expect(await screen.findByText('Aún no hay actividad.')).toBeTruthy();
      expect(screen.getByText(DEMO_BANNER)).toBeTruthy();
      expect(screen.queryByText('Borrar mi cuenta')).toBeNull();

      await press('Regresar');
      await press(/^Aviso de privacidad/);
      expect(await screen.findByText('Versión 1')).toBeTruthy();
      expect(screen.getByText(DEMO_BANNER)).toBeTruthy();
    });

    it('cannot open the deletion by its address', async () => {
      fakeServer({ [ROUTES.me]: [demoProfile] });
      storeSession({ demo: true });
      await open('/delete-account');

      expect(await screen.findByText(HOME)).toBeTruthy();
      expect(screen.queryByText('Borrar tu cuenta')).toBeNull();
    });

    it('is recognized by the server even if the phone did not know', async () => {
      fakeServer({ [ROUTES.me]: [demoProfile] });
      storeSession();
      await open();

      expect(await screen.findByText(DEMO_BANNER)).toBeTruthy();
    });
  });

  it.each([
    [false, 'Para continuar, tendrás que entrar de nuevo con Google.'],
    [true, 'No podrás volver a abrir este demo.'],
  ])('signs out without network after asking (demo: %s)', async (demo, detail) => {
    fakeServer({
      [ROUTES.me]: [noAnswer],
      [ROUTES.notice]: [notice()],
      [ROUTES.logout]: [noAnswer],
    });
    storeSession({ demo });
    await open('/settings');
    await fireEvent.press(await screen.findByRole('button', { name: 'Cerrar sesión' }));
    expect(jest.mocked(Alert.alert).mock.calls[0]![1]).toBe(detail);
    expect(keychain.items.size).toBe(1);

    await chooseInAlert('Cerrar sesión');
    expect(await screen.findByText('Continuar con Google')).toBeTruthy();
    expect(keychain.items.size).toBe(0);
  });

  it('forgets the profile of the previous account', async () => {
    const server = fakeServer({
      [ROUTES.me]: [profile()],
      [ROUTES.notice]: [notice()],
      [ROUTES.logout]: [noContent],
      'POST /api/v1/auth/demo': [problem(503)],
    });
    storeSession();
    await open('/settings');
    await screen.findByText('Mariana Ejemplo');
    await press('Cerrar sesión');
    await chooseInAlert('Cerrar sesión');
    await screen.findByText('Continuar con Google');

    expect(screen.queryByText('Mariana Ejemplo')).toBeNull();
    expect(server.to(ROUTES.logout)).toHaveLength(1);
  });
});
