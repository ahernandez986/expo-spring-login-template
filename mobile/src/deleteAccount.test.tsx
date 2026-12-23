import { createHash } from 'node:crypto';

import { act, screen } from 'expo-router/testing-library';
import { useFonts } from 'expo-font';
import * as WebBrowser from 'expo-web-browser';

import * as keychain from '../__mocks__/expo-secure-store';
import { getBaseUrl } from './api/baseUrl';
import { HOME, RETURN, ROUTES, googleReturns, noContent, notice, open, press, profile, storeSession } from './testing/app';
import { BASE_URL, delayed, fakeServer, json, noAnswer, problem } from './testing/fakeServer';

jest.mock('expo-font');
jest.mock('./api/baseUrl');

const CODE = 'c'.repeat(43);
const PERMISSION = 'p'.repeat(43);
const START = `/api/v1/auth/reauth/start?request_id=${'r'.repeat(43)}`;

const openBrowser = jest.mocked(WebBrowser.openAuthSessionAsync);
const granted = (expiresIn = 300) => json({ permission: PERMISSION, expiresIn });
const expired = json({ type: '/problems/reauthentication-required', title: 'Forbidden', status: 403 }, 403);

interface ReauthBody {
  state: string;
  codeChallenge: string;
}

function start(routes: Parameters<typeof fakeServer>[0] = {}, values: Record<string, string> = { code: CODE }, address = RETURN) {
  const server = fakeServer({
    [ROUTES.me]: [profile()],
    [ROUTES.notice]: [notice()],
    [ROUTES.reauth]: [json({ startPath: START })],
    [ROUTES.reauthExchange]: [granted()],
    ...routes,
  });
  googleReturns(() => (server.to(ROUTES.reauth).at(-1)!.body as ReauthBody).state, values, address);
  return server;
}

async function confirmIdentity() {
  await open('/delete-account');
  await press('Confirmar mi identidad');
}

describe('delete account', () => {
  beforeEach(() => {
    keychain.items.clear();
    jest.clearAllMocks();
    jest.mocked(useFonts).mockReturnValue([true, null]);
    jest.mocked(getBaseUrl).mockReturnValue(BASE_URL);
    storeSession();
  });
  afterEach(() => {
    jest.useRealTimers();
    jest.restoreAllMocks();
  });

  it('confirms the identity in an ephemeral browser, asks again and deletes', async () => {
    const { to } = start({ [ROUTES.deleteMe]: [noContent] });
    await confirmIdentity();
    expect(await screen.findByText('¿Borrar tu cuenta para siempre?')).toBeTruthy();
    expect(to(ROUTES.deleteMe)).toHaveLength(0);

    const request = to(ROUTES.reauth)[0]!;
    const { codeVerifier, code } = to(ROUTES.reauthExchange)[0]!.body as { code: string; codeVerifier: string };
    expect(request.body).toEqual({
      redirectUri: RETURN,
      state: expect.stringMatching(/^[A-Za-z0-9_-]{43}$/),
      codeChallenge: createHash('sha256').update(codeVerifier).digest('base64url'),
      codeChallengeMethod: 'S256',
    });
    expect(code).toBe(CODE);
    expect(request.authorization).toBe('Bearer access-1');
    expect(openBrowser).toHaveBeenCalledWith(BASE_URL + START, RETURN, { preferEphemeralSession: true });

    await press('Borrar definitivamente');
    expect(await screen.findByText(/Tu cuenta se borró/)).toBeTruthy();
    expect(to(ROUTES.deleteMe)[0]?.permission).toBe(PERMISSION);
    expect(keychain.items.size).toBe(0);
    expect(screen).toHavePathname('/welcome');
  });

  it('keeps the account if the person changes their mind', async () => {
    const { to } = start();
    await confirmIdentity();
    await press('Conservar mi cuenta');

    expect(await screen.findByText(HOME)).toBeTruthy();
    expect(to(ROUTES.deleteMe)).toHaveLength(0);
    expect(keychain.items.size).toBe(1);
  });

  it('returns to the explanation when the permission expires on the screen', async () => {
    const { to } = start({ [ROUTES.reauthExchange]: [granted(1)] });
    await confirmIdentity();

    expect(await screen.findByText(/La confirmación venció/, undefined, { timeout: 3_000 })).toBeTruthy();
    expect(screen.getByRole('button', { name: 'Confirmar mi identidad' })).toBeTruthy();
    expect(screen.queryByRole('button', { name: 'Borrar definitivamente' })).toBeNull();
    expect(to(ROUTES.deleteMe)).toHaveLength(0);
  });

  it('returns to the explanation when the server says that the permission expired', async () => {
    start({ [ROUTES.deleteMe]: [expired] });
    await confirmIdentity();
    await press('Borrar definitivamente');

    expect(await screen.findByText(/La confirmación venció/)).toBeTruthy();
    expect(keychain.items.size).toBe(1);
  });

  it('does not say that it deleted the account without an answer, and a 401 on the retry ends the session', async () => {
    const { to } = start({ [ROUTES.deleteMe]: [noAnswer, problem(401)], [ROUTES.refresh]: [problem(401)] });
    await confirmIdentity();
    await press('Borrar definitivamente');
    expect(await screen.findByText('No sabemos si tu cuenta se borró')).toBeTruthy();
    expect(keychain.items.size).toBe(1);

    await press('Reintentar');
    expect(await screen.findByText(/es probable que tu cuenta ya se haya borrado/)).toBeTruthy();
    expect(to(ROUTES.deleteMe).map(({ permission }) => permission)).toEqual([PERMISSION, PERMISSION]);
    expect(keychain.items.size).toBe(0);
  });

  it('retries with the same permission if the server failed', async () => {
    start({ [ROUTES.deleteMe]: [problem(500), noContent] });
    await confirmIdentity();
    await press('Borrar definitivamente');
    expect(await screen.findByText('No pudimos confirmar el borrado')).toBeTruthy();

    await press('Reintentar');
    expect(await screen.findByText(/Tu cuenta se borró/)).toBeTruthy();
  });

  it('only says that the session ended if the first attempt was rejected', async () => {
    start({ [ROUTES.deleteMe]: [problem(401)], [ROUTES.refresh]: [problem(401)] });
    await confirmIdentity();
    await press('Borrar definitivamente');

    expect(await screen.findByText('Tu sesión terminó. Para continuar, entra de nuevo.')).toBeTruthy();
  });

  it('does not delete twice', async () => {
    const answer = delayed();
    const { to } = start({ [ROUTES.deleteMe]: [answer.answer] });
    await confirmIdentity();
    await press('Borrar definitivamente');
    expect(await screen.findByText('Borrando tu cuenta…')).toBeTruthy();
    expect(screen.queryByRole('button', { name: 'Borrar definitivamente' })).toBeNull();
    await act(async () => answer.send(noContent));

    expect(to(ROUTES.deleteMe)).toHaveLength(1);
  });

  it.each([
    ['another Google account', { error: 'unauthorized_account' }, RETURN, 'Esa es otra cuenta de Google'],
    ['another state', { code: CODE, state: 's'.repeat(43) }, RETURN, 'No pudimos confirmar tu identidad'],
    ['another address', { code: CODE }, 'yourscheme://other', 'No pudimos confirmar tu identidad'],
    ['a code with another format', { code: 'short' }, RETURN, 'No pudimos confirmar tu identidad'],
  ])('gets no permission with %s', async (_, values, address, title) => {
    const { to } = start({}, values, address);
    await confirmIdentity();

    expect(await screen.findByText(title)).toBeTruthy();
    expect(screen.getByText(/Tu cuenta sigue igual/)).toBeTruthy();
    expect(to(ROUTES.reauthExchange)).toHaveLength(0);
    await press('Regresar');
    expect(await screen.findByText('Borrar tu cuenta')).toBeTruthy();
  });

  it('explains that the person closed the browser', async () => {
    start();
    openBrowser.mockResolvedValue({ type: 'cancel' as WebBrowser.WebBrowserResultType });
    await confirmIdentity();

    expect(await screen.findByText('No confirmaste tu identidad. Tu cuenta sigue igual.')).toBeTruthy();
  });

  it.each([
    ['no network', noAnswer, 'Sin conexión con el servidor', true],
    ['a failure', problem(503), 'Servidor no disponible', true],
    ['too many attempts', problem(429, { 'Retry-After': '90' }), 'Demasiados intentos', false],
    ['an address outside the API', json({ startPath: '@example.com/api/v1/auth/reauth/start' }), 'No pudimos confirmar tu identidad', true],
  ])('does not open the browser with %s', async (_, answer, title, retry) => {
    start({ [ROUTES.reauth]: [answer] });
    await confirmIdentity();

    expect(await screen.findByText(title)).toBeTruthy();
    expect(screen.queryByRole('button', { name: 'Reintentar' }) !== null).toBe(retry);
    expect(openBrowser).not.toHaveBeenCalled();
  });

  it.each([
    ['an expired code', problem(400), 'La confirmación venció'],
    ['no answer', noAnswer, 'Sin conexión con el servidor'],
    ['a permission with another format', json({ permission: 'short', expiresIn: 300 }), 'No pudimos confirmar tu identidad'],
  ])('explains %s in the exchange, and can start again', async (_, answer, title) => {
    const { to } = start({ [ROUTES.reauthExchange]: [answer, granted()] });
    await confirmIdentity();
    expect(await screen.findByText(title)).toBeTruthy();

    await press('Reintentar');
    expect(await screen.findByText('¿Borrar tu cuenta para siempre?')).toBeTruthy();
    expect(new Set(to(ROUTES.reauth).map(({ body }) => (body as ReauthBody).state)).size).toBe(2);
  });

  it('does not open the browser if the person left while the server was waking up', async () => {
    const request = delayed();
    start({ [ROUTES.reauth]: [request.answer] });
    await confirmIdentity();
    await press('Regresar');
    expect(await screen.findByText(HOME)).toBeTruthy();
    await act(async () => request.send(json({ startPath: START })));

    expect(openBrowser).not.toHaveBeenCalled();
  });
});
