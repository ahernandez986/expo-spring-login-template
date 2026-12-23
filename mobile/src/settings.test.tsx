import { fireEvent, screen } from 'expo-router/testing-library';
import { useFonts } from 'expo-font';
import { Alert } from 'react-native';

import * as keychain from '../__mocks__/expo-secure-store';
import { getBaseUrl } from './api/baseUrl';
import { identity } from './identity';
import {
  ROUTES,
  chooseInAlert,
  noContent,
  notice,
  open,
  press,
  profile,
  storeSession,
} from './testing/app';
import { BASE_URL, fakeServer, noAnswer } from './testing/fakeServer';

jest.mock('expo-font');
jest.mock('./api/baseUrl');
jest.mock('./settings/appVersion', () => ({ appVersion: () => '1.2.3' }));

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

  it('signs out without network after asking', async () => {
    fakeServer({
      [ROUTES.me]: [noAnswer],
      [ROUTES.notice]: [notice()],
      [ROUTES.logout]: [noAnswer],
    });
    storeSession();
    await open('/settings');
    await fireEvent.press(await screen.findByRole('button', { name: 'Cerrar sesión' }));
    expect(jest.mocked(Alert.alert).mock.calls[0]![1]).toBe('Para continuar, tendrás que entrar de nuevo con Google.');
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
