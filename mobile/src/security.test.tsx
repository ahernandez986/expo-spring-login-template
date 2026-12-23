import { act, screen, within } from 'expo-router/testing-library';
import { useFonts } from 'expo-font';
import { Alert } from 'react-native';

import * as passcode from '../__mocks__/expo-local-authentication';
import * as keychain from '../__mocks__/expo-secure-store';
import { getBaseUrl } from './api/baseUrl';
import { colors } from './theme/tokens';
import { ROUTES, chooseInAlert, noContent, notice, open, press, profile, storeSession } from './testing/app';
import { BASE_URL, delayed, fakeServer, json, noAnswer, problem } from './testing/fakeServer';

jest.mock('expo-font');
jest.mock('./api/baseUrl');

const IPAD = '0b7ad0b0-0000-4000-8000-000000000002';
const REVOKE_IPAD = `DELETE /api/v1/sessions/${IPAD}`;
const ago = (days: number) => new Date(Date.now() - days * 86_400_000).toISOString();

const phone = {
  id: '0b7ad0b0-0000-4000-8000-000000000001',
  deviceName: 'iPhone 17',
  startedAt: ago(9),
  lastUsedAt: ago(0),
  current: true,
};
const ipad = { id: IPAD, deviceName: 'iPad', startedAt: ago(9), lastUsedAt: ago(3), current: false };
const event = (type: string, index = 0, deviceName: string | undefined = 'iPhone 17') => ({
  id: `0b7ad0b0-0000-4000-8000-1${String(index).padStart(11, '0')}`,
  type,
  deviceName,
  occurredAt: '2025-12-12T18:00:00Z',
});

const sessions = (...list: object[]) => json({ sessions: list });
const events = (...list: object[]) => json({ events: list });
const account = { [ROUTES.me]: [profile()], [ROUTES.notice]: [notice()] };

describe('security', () => {
  beforeEach(() => {
    keychain.items.clear();
    jest.clearAllMocks();
    jest.mocked(useFonts).mockReturnValue([true, null]);
    jest.mocked(getBaseUrl).mockReturnValue(BASE_URL);
    jest.spyOn(Alert, 'alert').mockImplementation(() => {});
    storeSession();
  });
  afterEach(() => jest.restoreAllMocks());

  it('lists the sessions and marks the one of this phone', async () => {
    fakeServer({ ...account, [ROUTES.sessions]: [sessions(phone, ipad)], [ROUTES.events]: [events()] });
    await open('/settings');
    await press(/^Seguridad/);

    expect(await screen.findByText('Este dispositivo · activo ahora')).toBeTruthy();
    expect(screen.getByText('Último uso hace 3 días')).toBeTruthy();
    expect(screen.queryByRole('button', { name: 'Cerrar la sesión de iPhone 17' })).toBeNull();
  });

  it('closes one session after asking, and updates the list', async () => {
    const { to } = fakeServer({
      ...account,
      [ROUTES.sessions]: [sessions(phone, ipad), sessions(phone)],
      [ROUTES.events]: [events(), events(event('SESSION_REVOKED', 1, 'iPad'))],
      [REVOKE_IPAD]: [noContent],
    });
    await open('/security');
    await press('Cerrar la sesión de iPad');
    expect(to(REVOKE_IPAD)).toHaveLength(0);

    await chooseInAlert('Cerrar');
    expect(await screen.findByText('La sesión se cerró.')).toBeTruthy();
    expect(screen.getByText('Sesión revocada · iPad')).toBeTruthy();
    expect(screen.queryByText('Último uso hace 3 días')).toBeNull();
    expect(screen.queryByRole('button', { name: 'Cerrar las demás sesiones' })).toBeNull();
    expect(to(REVOKE_IPAD)).toHaveLength(1);
  });

  describe('the passcode of the phone', () => {
    const askToClose = async (button: string) => {
      const server = fakeServer({
        ...account,
        [ROUTES.sessions]: [sessions(phone, ipad)],
        [ROUTES.events]: [events()],
        [REVOKE_IPAD]: [noContent],
        [ROUTES.revokeOthers]: [noContent],
      });
      await open('/security');
      await press(button);
      expect(jest.mocked(Alert.alert).mock.calls.at(-1)![1]).toMatch(/te lo pediremos/);
      expect(passcode.authenticateAsync).not.toHaveBeenCalled();
      await chooseInAlert('Cerrar');
      return { closed: () => server.to(REVOKE_IPAD).length + server.to(ROUTES.revokeOthers).length };
    };
    const BUTTONS = ['Cerrar la sesión de iPad', 'Cerrar las demás sesiones'];

    it.each([
      [BUTTONS[0]!, 'Confirma que eres tú para cerrar la sesión de iPad.'],
      [BUTTONS[1]!, 'Confirma que eres tú para cerrar las demás sesiones.'],
    ])('is needed for "%s"', async (button, promptMessage) => {
      let answer: (result: { success: true }) => void = () => {};
      passcode.authenticateAsync.mockReturnValueOnce(new Promise((resolve) => (answer = resolve)));
      const { closed } = await askToClose(button);
      expect(passcode.authenticateAsync.mock.calls).toEqual([[{ promptMessage, cancelLabel: 'Cancelar' }]]);
      expect(closed()).toBe(0);

      await act(async () => answer({ success: true }));
      expect(closed()).toBe(1);
    });

    it.each([
      ['user_cancel', 0],
      ['system_cancel', 1],
      ['app_cancel', 1],
    ])('closes nothing after %s', async (error, explained) => {
      passcode.authenticateAsync.mockResolvedValueOnce({ success: false, error });
      const { closed } = await askToClose(BUTTONS[0]!);

      expect(closed()).toBe(0);
      expect(screen.queryByText(/No pudimos confirmar/)).toBeNull();
      expect(screen.queryAllByText('La confirmación se interrumpió, así que no cerramos nada.')).toHaveLength(explained);
      await press(BUTTONS[0]!);
      await chooseInAlert('Cerrar');
      expect(closed()).toBe(1);
    });

    it.each(['authentication_failed', 'lockout'])('closes nothing and explains it after %s', async (error) => {
      passcode.authenticateAsync.mockResolvedValueOnce({ success: false, error });
      const { closed } = await askToClose(BUTTONS[1]!);

      expect(await screen.findByText(/No pudimos confirmar que eres tú/)).toBeTruthy();
      expect(closed()).toBe(0);
    });

    it('closes nothing if the phone cannot ask', async () => {
      passcode.authenticateAsync.mockRejectedValueOnce(new Error('invented'));
      const { closed } = await askToClose(BUTTONS[0]!);

      expect(await screen.findByText(/No pudimos confirmar que eres tú/)).toBeTruthy();
      expect(closed()).toBe(0);
    });

    it('is not asked in a phone without one', async () => {
      passcode.getEnrolledLevelAsync.mockResolvedValueOnce(passcode.SecurityLevel.NONE);
      const { closed } = await askToClose(BUTTONS[0]!);

      expect(await screen.findByText('La sesión se cerró.')).toBeTruthy();
      expect(passcode.authenticateAsync).not.toHaveBeenCalled();
      expect(closed()).toBe(1);
    });
  });

  it('takes a session that was already closed as closed', async () => {
    fakeServer({
      ...account,
      [ROUTES.sessions]: [sessions(phone, ipad), noAnswer],
      [ROUTES.events]: [events()],
      [REVOKE_IPAD]: [problem(404)],
    });
    await open('/security');
    await press('Cerrar la sesión de iPad');
    await chooseInAlert('Cerrar');

    expect(await screen.findByText('La sesión se cerró.')).toBeTruthy();
    expect(screen.queryByText('iPad')).toBeNull();
    expect(screen.getByText('iPhone 17')).toBeTruthy();
  });

  it('closes the other sessions and keeps this one', async () => {
    const { to } = fakeServer({
      ...account,
      [ROUTES.sessions]: [sessions(phone, ipad), noAnswer],
      [ROUTES.events]: [events()],
      [ROUTES.revokeOthers]: [noContent],
    });
    await open('/security');
    await press('Cerrar las demás sesiones');
    await chooseInAlert('Cerrar');

    expect(await screen.findByText('Las demás sesiones se cerraron.')).toBeTruthy();
    expect(screen.queryByText('iPad')).toBeNull();
    expect(screen.getByText('iPhone 17')).toBeTruthy();
    expect(to(ROUTES.revokeOthers)).toHaveLength(1);
  });

  it('keeps the session in the list if it could not be closed', async () => {
    const revoke = delayed();
    fakeServer({
      ...account,
      [ROUTES.sessions]: [sessions(phone, ipad)],
      [ROUTES.events]: [events()],
      [REVOKE_IPAD]: [revoke.answer],
    });
    await open('/security');
    await press('Cerrar la sesión de iPad');
    await chooseInAlert('Cerrar');
    expect(screen.getByRole('button', { name: 'Cerrar las demás sesiones' })).toBeDisabled();
    expect(screen.getByText('Cerrando…')).toBeTruthy();
    await act(async () => revoke.send(problem(503)));

    expect(await screen.findByText(/El servidor no pudo cerrar la sesión/)).toHaveStyle({ color: colors.danger });
    expect(await screen.findByRole('button', { name: 'Cerrar la sesión de iPad' })).toBeEnabled();
  });

  it.each([
    [problem(503), /no pudo cerrar las demás sesiones/],
    [noAnswer, /no sabemos si se cerraron/],
  ])('speaks of all the others if they could not be closed', async (answer, text) => {
    fakeServer({
      ...account,
      [ROUTES.sessions]: [sessions(phone, ipad)],
      [ROUTES.events]: [events()],
      [ROUTES.revokeOthers]: [answer],
    });
    await open('/security');
    await press('Cerrar las demás sesiones');
    await chooseInAlert('Cerrar');

    expect(await screen.findByText(text)).toBeTruthy();
  });

  it('checks the list again if it does not know whether the session was closed', async () => {
    const { to } = fakeServer({
      ...account,
      [ROUTES.sessions]: [sessions(phone, ipad), sessions(phone)],
      [ROUTES.events]: [events()],
      [REVOKE_IPAD]: [noAnswer],
    });
    await open('/security');
    await press('Cerrar la sesión de iPad');
    await chooseInAlert('Cerrar');

    expect(await screen.findByText(/no sabemos si se cerró/)).toBeTruthy();
    expect(screen.queryByText('iPad')).toBeNull();
    expect(to(ROUTES.sessions)).toHaveLength(2);
  });

  it('shows the type, the device and the date of each event, and reuse as an alert', async () => {
    fakeServer({
      ...account,
      [ROUTES.sessions]: [sessions(phone)],
      [ROUTES.events]: [
        events(
          event('SIGNED_IN', 1),
          event('SIGNED_OUT', 2),
          event('REFRESH_REUSE_DETECTED', 3),
          event('EMAIL_REMOVED', 4),
          event('REAUTHENTICATED', 5),
          { ...event('SOMETHING_NEW', 6), deviceName: undefined },
        ),
      ],
    });
    await open('/security');

    expect(await screen.findByText('Inicio de sesión · iPhone 17')).toBeTruthy();
    expect(screen.getByText('Cierre de sesión · iPhone 17')).toBeTruthy();
    expect(screen.getByText('Acceso retirado · iPhone 17')).toBeTruthy();
    expect(screen.getByText('Identidad confirmada · iPhone 17')).toBeTruthy();
    expect(screen.getByText('Otra actividad')).toBeTruthy();
    expect(screen.getAllByText('12 dic 2025')).toHaveLength(6);
    expect(screen.getByText('Sesión revocada por reúso · iPhone 17')).toHaveStyle({ color: colors.danger });
    expect(screen.getByText('Inicio de sesión · iPhone 17')).not.toHaveStyle({ color: colors.danger });
  });

  it('shows ten events until the person asks for more', async () => {
    fakeServer({
      ...account,
      [ROUTES.sessions]: [sessions(phone)],
      [ROUTES.events]: [events(...Array.from({ length: 12 }, (_, index) => event('SIGNED_IN', index)))],
    });
    await open('/security');
    expect(await screen.findAllByText('Inicio de sesión · iPhone 17')).toHaveLength(10);

    await press('Ver más actividad');
    expect(screen.getAllByText('Inicio de sesión · iPhone 17')).toHaveLength(12);
    expect(screen.queryByRole('button', { name: 'Ver más actividad' })).toBeNull();
  });

  it.each([
    ['Sin conexión con el servidor', noAnswer],
    ['Servidor no disponible', problem(500)],
  ])('explains "%s" and recovers', async (title, answer) => {
    const server = fakeServer({ ...account, [ROUTES.sessions]: [answer], [ROUTES.events]: [events()] });
    await open('/security');
    expect(await screen.findByText(title)).toBeTruthy();
    expect(screen.getByRole('button', { name: 'Borrar mi cuenta' })).toBeTruthy();

    server.answer(ROUTES.sessions, sessions(phone));
    await press('Reintentar');
    expect(await screen.findByText('Sesiones activas')).toBeTruthy();
  });

  it('returns to the welcome screen on the next request if another device closed this session', async () => {
    fakeServer({
      ...account,
      [ROUTES.sessions]: [sessions(phone, ipad)],
      [ROUTES.events]: [events()],
      [REVOKE_IPAD]: [problem(401)],
      [ROUTES.refresh]: [problem(401)],
    });
    await open('/security');
    await press('Cerrar la sesión de iPad');
    await chooseInAlert('Cerrar');

    expect(await screen.findByText(/Tu sesión terminó/)).toBeTruthy();
    expect(screen).toHavePathname('/welcome');
    expect(keychain.items.size).toBe(0);
  });

  it('keeps the title and the buttons reachable for VoiceOver', async () => {
    fakeServer({ ...account, [ROUTES.sessions]: [sessions(phone, ipad)], [ROUTES.events]: [events()] });
    await open('/security');

    expect(await screen.findByRole('header', { name: 'Seguridad' })).toBeTruthy();
    expect(within(screen.getByRole('button', { name: 'Cerrar la sesión de iPad' })).getByText('Cerrar')).toBeTruthy();
  });
});
