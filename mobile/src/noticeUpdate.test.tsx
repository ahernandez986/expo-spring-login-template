import { act, fireEvent, screen } from 'expo-router/testing-library';
import { useFonts } from 'expo-font';
import { Alert, AppState } from 'react-native';

import * as keychain from '../__mocks__/expo-secure-store';
import { getBaseUrl } from './api/baseUrl';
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
import { BASE_URL, REFRESH_2, delayed, fakeServer, json, noAnswer, problem, tokens } from './testing/fakeServer';

jest.mock('expo-font');
jest.mock('./api/baseUrl');

const TITLE = 'Actualizamos el aviso de privacidad';
const outdated = json({ type: '/problems/privacy-notice-outdated', title: 'Forbidden', status: 403 }, 403);
const renewed = json(tokens('access-2', REFRESH_2));

describe('notice update', () => {
  beforeEach(() => {
    keychain.items.clear();
    jest.clearAllMocks();
    jest.mocked(useFonts).mockReturnValue([true, null]);
    jest.mocked(getBaseUrl).mockReturnValue(BASE_URL);
    jest.spyOn(Alert, 'alert').mockImplementation(() => {});
    storeSession();
  });
  afterEach(() => jest.restoreAllMocks());

  it('does not appear while the accepted version is the current one', async () => {
    const { to } = fakeServer({ [ROUTES.me]: [profile('1')], [ROUTES.notice]: [notice('1')] });
    await open('/notice-update');
    expect(await screen.findByText(HOME)).toBeTruthy();
    await act(async () => {});

    expect(to(ROUTES.notice)).toHaveLength(1);
    expect(screen.queryByText(TITLE)).toBeNull();
  });

  it('asks to accept a new version, and renews the session afterwards', async () => {
    const { sent, to } = fakeServer({
      [ROUTES.me]: [profile('1'), profile('2')],
      [ROUTES.notice]: [notice('2')],
      [ROUTES.accept]: [noContent],
      [ROUTES.refresh]: [renewed],
    });
    await open();
    expect(await screen.findByText(TITLE)).toBeTruthy();
    expect(screen.getByText(/acepta la versión 2/)).toBeTruthy();
    expect(screen.getByText(/Tus datos no se borran, salvo que tú lo pidas/)).toBeTruthy();
    expect(to(ROUTES.accept)).toHaveLength(0);

    await press('Aceptar y continuar');
    expect(await screen.findByText(HOME)).toBeTruthy();
    expect(to(ROUTES.accept)[0]?.body).toEqual({ version: '2' });
    const order = sent.map(({ route }) => route);
    expect(order.indexOf(ROUTES.refresh)).toBeGreaterThan(order.indexOf(ROUTES.accept));
    expect(to(ROUTES.me).at(-1)?.authorization).toBe('Bearer access-2');
    expect(keychain.items.get('session')).toContain(REFRESH_2);
  });

  it('notices the change when the person comes back to the app', async () => {
    const listen = jest.spyOn(AppState, 'addEventListener');
    const server = fakeServer({ [ROUTES.me]: [profile('1')], [ROUTES.notice]: [notice('1')] });
    await open();
    await screen.findByText(HOME);
    server.answer(ROUTES.notice, notice('2'));
    const changes = listen.mock.calls.filter(([type]) => type === 'change').map(([, listener]) => listener);
    await act(async () => changes.forEach((listener) => listener('active')));

    expect(await screen.findByText(TITLE)).toBeTruthy();
  });

  it('notices the change when the server rejects a request', async () => {
    const server = fakeServer({
      [ROUTES.me]: [profile('1')],
      [ROUTES.notice]: [notice('1')],
      [ROUTES.sessions]: [outdated],
      [ROUTES.events]: [outdated],
      [ROUTES.refresh]: [renewed],
    });
    await open('/settings');
    await screen.findByText('Mariana Ejemplo');
    await act(async () => {});
    server.answer(ROUTES.notice, notice('2'));
    await press(/^Seguridad/);

    expect(await screen.findByText(/acepta la versión 2/)).toBeTruthy();
    expect(screen).toHavePathname('/notice-update');
  });

  it('only renews the session if the person accepted it in another device', async () => {
    const { to } = fakeServer({
      [ROUTES.me]: [profile('2')],
      [ROUTES.notice]: [notice('2')],
      [ROUTES.sessions]: [outdated, json({ sessions: [] })],
      [ROUTES.events]: [outdated, json({ events: [] })],
      [ROUTES.refresh]: [renewed],
    });
    await open('/security');

    expect(await screen.findByText('Aún no hay actividad.')).toBeTruthy();
    expect(to(ROUTES.refresh)).toHaveLength(1);
    expect(screen.queryByText(TITLE)).toBeNull();
  });

  it('says that the notice changed while the screen was open', async () => {
    const listen = jest.spyOn(AppState, 'addEventListener');
    const server = fakeServer({ [ROUTES.me]: [profile('1')], [ROUTES.notice]: [notice('2')] });
    await open();
    await screen.findByText(/acepta la versión 2/);
    await act(async () => {});
    expect(screen.queryByText(/El aviso cambió otra vez/)).toBeNull();
    server.answer(ROUTES.notice, notice('3'));
    const changes = listen.mock.calls.filter(([type]) => type === 'change').map(([, listener]) => listener);
    await act(async () => changes.forEach((listener) => listener('active')));

    expect(await screen.findByText(/El aviso cambió otra vez/)).toBeTruthy();
    expect(screen.getByText(/acepta la versión 3/)).toBeTruthy();
  });

  it('ignores a 403 for another reason', async () => {
    fakeServer({
      [ROUTES.me]: [profile('1')],
      [ROUTES.notice]: [notice('1')],
      [ROUTES.sessions]: [problem(403)],
      [ROUTES.events]: [problem(403)],
    });
    await open('/security');

    expect(await screen.findByText('Servidor no disponible')).toBeTruthy();
    expect(screen.queryByText(TITLE)).toBeNull();
  });

  it('tells the truth to whoever never accepted a version', async () => {
    fakeServer({ [ROUTES.me]: [profile(null)], [ROUTES.notice]: [notice('1')] });
    await open();

    expect(await screen.findByText('Acepta el aviso de privacidad')).toBeTruthy();
    expect(screen.getByText(/borraremos tu cuenta a partir de las 24 horas/)).toBeTruthy();
    expect(screen.queryByText(/Tus datos no se borran/)).toBeNull();
  });

  it('never asks the demo', async () => {
    const { to } = fakeServer({ [ROUTES.me]: [demoProfile], [ROUTES.notice]: [notice('2')] });
    storeSession({ demo: true });
    await open('/settings');
    await screen.findByText(/^Termina el/);

    expect(to(ROUTES.notice)).toHaveLength(0);
    expect(screen.queryByText(TITLE)).toBeNull();
  });

  it('shows the newest version if it changed while the person was reading', async () => {
    const server = fakeServer({
      [ROUTES.me]: [profile('1'), profile('3')],
      [ROUTES.notice]: [notice('2')],
      [ROUTES.accept]: [problem(409), noContent],
      [ROUTES.refresh]: [renewed],
    });
    const { to } = server;
    await open();
    await screen.findByText(/acepta la versión 2/);
    await act(async () => {});
    server.answer(ROUTES.notice, notice('3'));
    await press('Aceptar y continuar');
    expect(await screen.findByText(/El aviso cambió otra vez/)).toBeTruthy();
    expect(screen.getByText(/acepta la versión 3/)).toBeTruthy();
    expect(to(ROUTES.refresh)).toHaveLength(0);

    await press('Aceptar y continuar');
    expect(await screen.findByText(HOME)).toBeTruthy();
    expect(to(ROUTES.accept).map(({ body }) => body)).toEqual([{ version: '2' }, { version: '3' }]);
  });

  it.each([
    ['the acceptance', { [ROUTES.accept]: [noAnswer, noContent], [ROUTES.refresh]: [renewed] }],
    ['the renewal', { [ROUTES.accept]: [noContent], [ROUTES.refresh]: [noAnswer, renewed] }],
  ])('can try again if %s got no answer', async (_, routes) => {
    fakeServer({ [ROUTES.me]: [profile('1'), profile('2')], [ROUTES.notice]: [notice('2')], ...routes });
    await open();
    await press('Aceptar y continuar');
    expect(await screen.findByText(/No pudimos guardar tu respuesta/)).toBeTruthy();
    expect(screen).toHavePathname('/notice-update');

    await press('Aceptar y continuar');
    expect(await screen.findByText(HOME)).toBeTruthy();
  });

  it('does not accept twice', async () => {
    const accepting = delayed();
    const { to } = fakeServer({
      [ROUTES.me]: [profile('1'), profile('2')],
      [ROUTES.notice]: [notice('2')],
      [ROUTES.accept]: [accepting.answer],
      [ROUTES.refresh]: [renewed],
    });
    await open();
    await press('Aceptar y continuar');
    expect(screen.getByRole('button', { name: 'Guardando…' })).toBeDisabled();
    await act(async () => accepting.send(noContent));

    expect(await screen.findByText(HOME)).toBeTruthy();
    expect(to(ROUTES.accept)).toHaveLength(1);
  });

  it('opens the whole notice and returns', async () => {
    fakeServer({ [ROUTES.me]: [profile('1')], [ROUTES.notice]: [notice('2')] });
    await open();
    await fireEvent.press(await screen.findByRole('link', { name: 'Leer el aviso completo' }));
    expect(await screen.findByText('Versión 2')).toBeTruthy();

    await press('Regresar');
    expect(await screen.findByText(TITLE)).toBeTruthy();
  });

  it('closes the session of whoever rejects it, without deleting the account', async () => {
    const { sent } = fakeServer({
      [ROUTES.me]: [profile('1')],
      [ROUTES.notice]: [notice('2')],
      [ROUTES.logout]: [noContent],
    });
    await open();
    await press('No acepto');
    expect(keychain.items.size).toBe(1);

    await chooseInAlert('Cerrar sesión');
    expect(await screen.findByText('Continuar con Google')).toBeTruthy();
    expect(keychain.items.size).toBe(0);
    expect(sent.filter(({ route }) => route.startsWith('DELETE'))).toHaveLength(0);
  });

  it('offers to delete the account to whoever rejects it', async () => {
    fakeServer({ [ROUTES.me]: [profile('1')], [ROUTES.notice]: [notice('2')] });
    await open();
    await press('No acepto');
    await chooseInAlert('Borrar mi cuenta');
    expect(await screen.findByText('Borrar tu cuenta')).toBeTruthy();

    await press('Cancelar');
    expect(await screen.findByText(TITLE)).toBeTruthy();
  });
});
