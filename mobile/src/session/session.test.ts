import * as keychain from '../../__mocks__/expo-secure-store';
import {
  BASE_URL,
  REFRESH_1,
  REFRESH_2,
  delayed,
  fakeServer,
  json,
  noAnswer,
  problem,
  tokens,
} from '../testing/fakeServer';
import { getMe, listSessions } from '../api/generated';
import { Session } from './session';

const ME = 'GET /api/v1/me';
const REFRESH = 'POST /api/v1/auth/refresh';
const LOGOUT = 'POST /api/v1/auth/logout';
const ACCEPT = 'POST /api/v1/me/privacy-acceptance';
const DELETE = 'DELETE /api/v1/me';
const noContent = () => new Response(null, { status: 204 });
const profile = json({ demo: true });
const later = (ms: number) => jest.spyOn(Date, 'now').mockReturnValue(Date.now() + ms);
const settle = () => new Promise((resolve) => setTimeout(resolve, 20));
const stored = () => JSON.parse(keychain.items.get('session') ?? 'null') as { refreshToken: string } | null;

async function signedIn(expiresIn = 900): Promise<Session> {
  const session = new Session(BASE_URL);
  await session.start(tokens('access-1', REFRESH_1, expiresIn), Date.now(), false);
  return session;
}

describe('Session', () => {
  beforeEach(() => {
    keychain.items.clear();
    jest.clearAllMocks();
  });
  afterEach(() => jest.restoreAllMocks());

  it('starts signed out in a new phone', async () => {
    const session = new Session(BASE_URL);
    expect(session.getState()).toEqual({ status: 'loading' });
    await session.restore();

    expect(session.getState()).toEqual({ status: 'signedOut', reason: null });
  });

  it('continues after the app closes', async () => {
    const { to } = fakeServer({ [ME]: [profile] });
    await signedIn();
    const reopened = new Session(BASE_URL);
    await reopened.restore();
    await reopened.check();

    expect(reopened.getState()).toMatchObject({ status: 'signedIn' });
    expect(to(ME)).toEqual([{ route: ME, authorization: 'Bearer access-1', body: null }]);
    expect(to(REFRESH)).toHaveLength(0);
  });

  it.each([
    { ...tokens('', REFRESH_1) },
    { ...tokens('access', 'other') },
    { ...tokens('access', REFRESH_1, 0) },
    {} as ReturnType<typeof tokens>,
  ])('rejects tokens that are not valid: %j', async (response) => {
    const session = new Session(BASE_URL);

    await expect(session.start(response, Date.now(), false)).resolves.toBe(false);
    expect(keychain.items.size).toBe(0);
  });

  it('renews once for simultaneous requests with an expired token', async () => {
    const { to } = fakeServer({
      [REFRESH]: [json(tokens('access-2', REFRESH_2)), problem(401)],
      [ME]: [profile],
      'GET /api/v1/sessions': [json({ sessions: [] })],
    });
    const session = await signedIn();
    later(900_000 - 29_000);
    await Promise.all([
      getMe({ client: session.client }),
      listSessions({ client: session.client }),
      getMe({ client: session.client }),
    ]);

    expect(to(REFRESH).map(({ body }) => body)).toEqual([{ refreshToken: REFRESH_1 }]);
    expect(to(ME).map(({ authorization }) => authorization)).toEqual(['Bearer access-2', 'Bearer access-2']);
    expect(stored()?.refreshToken).toBe(REFRESH_2);
    expect(session.getState()).toMatchObject({ status: 'signedIn' });
  });

  it('renews once when the server rejects a token, also for an answer that arrives late', async () => {
    const late = delayed();
    const { to } = fakeServer({
      [REFRESH]: [json(tokens('access-2', REFRESH_2)), problem(401)],
      [ME]: [problem(401), late.answer, profile],
    });
    const session = await signedIn();
    const first = getMe({ client: session.client });
    const second = getMe({ client: session.client });
    await first;
    await late.send(problem(401));

    expect((await second).data).toEqual({ demo: true });
    expect(to(REFRESH)).toHaveLength(1);
  });

  it('does not repeat a request forever', async () => {
    const { to } = fakeServer({ [REFRESH]: [json(tokens('access-2', REFRESH_2))], [ME]: [problem(401)] });
    const session = await signedIn();
    const { response } = await getMe({ client: session.client });

    expect(response?.status).toBe(401);
    expect(to(ME)).toHaveLength(2);
    expect(to(REFRESH)).toHaveLength(1);
  });

  it('ends when the server rejects the renewal', async () => {
    fakeServer({ [REFRESH]: [problem(401)], [ME]: [problem(401)] });
    const session = await signedIn();
    await session.check();

    expect(session.getState()).toEqual({ status: 'signedOut', reason: 'ended' });
    expect(keychain.items.size).toBe(0);
  });

  it('ends when the answer of a renewal was lost and the retry is rejected', async () => {
    const { to } = fakeServer({ [REFRESH]: [noAnswer, problem(401)], [ME]: [profile] });
    const session = await signedIn();
    later(900_000);
    await session.check();
    expect(session.getState()).toMatchObject({ status: 'signedIn' });

    await session.check();
    expect(session.getState()).toEqual({ status: 'signedOut', reason: 'ended' });
    expect(to(REFRESH)).toHaveLength(2);
    expect(to(ME)).toHaveLength(0);
  });

  it.each([
    ['no network', noAnswer],
    ['too many attempts', problem(429, { 'Retry-After': '60' })],
    ['an error of the server', problem(500)],
    ['a server that is not available', problem(503, { 'Retry-After': '60' })],
    ['an answer without tokens', json({})],
  ])('survives %s', async (_, answer) => {
    fakeServer({ [REFRESH]: [answer], [ME]: [profile] });
    const session = await signedIn();
    later(900_000);
    await session.check();

    expect(session.getState()).toMatchObject({ status: 'signedIn' });
    expect(stored()?.refreshToken).toBe(REFRESH_1);
  });

  it('does not spend the refresh token while the server is not awake', async () => {
    const { to } = fakeServer({ 'GET /actuator/health': [noAnswer] });
    const session = await signedIn();
    later(900_000);
    await session.check();

    expect(to(REFRESH)).toHaveLength(0);
    expect(session.getState()).toMatchObject({ status: 'signedIn' });
  });

  it('signs out without network', async () => {
    const { sent } = fakeServer({ [LOGOUT]: [noAnswer] });
    const session = await signedIn();
    await session.signOut();

    expect(session.getState()).toEqual({ status: 'signedOut', reason: null });
    expect(keychain.items.size).toBe(0);
    await settle();
    expect(sent.map(({ route, authorization }) => [route, authorization])).toEqual([[LOGOUT, 'Bearer access-1']]);
  });

  it('closes the session of the server with an expired token', async () => {
    const { to } = fakeServer({ [REFRESH]: [json(tokens('access-2', REFRESH_2))], [LOGOUT]: [noContent] });
    const session = await signedIn();
    later(900_000);
    await session.signOut();
    await settle();

    expect(to(LOGOUT).map(({ authorization }) => authorization)).toEqual(['Bearer access-2']);
    expect(session.getState()).toEqual({ status: 'signedOut', reason: null });
    expect(keychain.items.size).toBe(0);
  });

  it('does not come back when a renewal ends after signing out', async () => {
    const renewal = delayed();
    const { to } = fakeServer({ [REFRESH]: [renewal.answer], [ME]: [profile], [LOGOUT]: [noContent] });
    const session = await signedIn();
    later(900_000);
    const check = session.check();
    await settle();
    await session.signOut();
    await renewal.send(json(tokens('access-2', REFRESH_2)));
    await check;
    await settle();

    expect(session.getState()).toEqual({ status: 'signedOut', reason: null });
    expect(keychain.items.size).toBe(0);
    expect(to(LOGOUT).map(({ authorization }) => authorization)).toEqual(['Bearer access-2']);
    expect(to(REFRESH)).toHaveLength(1);
  });

  it('does not end a new session when an old renewal is rejected', async () => {
    const renewal = delayed();
    fakeServer({ [REFRESH]: [renewal.answer], [ME]: [profile], [LOGOUT]: [problem(401)] });
    const session = await signedIn();
    later(900_000);
    const check = session.check();
    await settle();
    await session.signOut();
    await session.start(tokens('access-new', REFRESH_2), Date.now(), false);
    await renewal.send(problem(401));
    await check;

    expect(session.getState()).toMatchObject({ status: 'signedIn' });
    expect(stored()?.refreshToken).toBe(REFRESH_2);
  });

  it('never sends the tokens to another server', async () => {
    const { sent } = fakeServer({});
    await signedIn();
    const other = new Session('http://192.0.2.10:8080');
    await other.restore();
    await other.check();

    expect(other.getState()).toEqual({ status: 'signedOut', reason: null });
    expect(sent).toHaveLength(0);
    expect(keychain.items.size).toBe(0);
  });

  it('does not repeat a request of one account with the tokens of the next one', async () => {
    const late = delayed();
    const { to } = fakeServer({ [ME]: [late.answer, profile], [LOGOUT]: [noContent] });
    const session = await signedIn();
    const request = getMe({ client: session.client });
    await settle();
    await session.signOut();
    await session.start(tokens('access-other', REFRESH_2), Date.now(), false);
    await late.send(problem(401));

    expect((await request).response?.status).toBe(401);
    expect(to(ME).map(({ authorization }) => authorization)).toEqual(['Bearer access-1']);
  });

  it('does not repeat a rejected request if the person signs out during the renewal', async () => {
    const renewal = delayed();
    const { to } = fakeServer({ [ME]: [problem(401), profile], [REFRESH]: [renewal.answer], [LOGOUT]: [noContent] });
    const session = await signedIn();
    const request = getMe({ client: session.client });
    await settle();
    await session.signOut();
    await renewal.send(json(tokens('access-2', REFRESH_2)));

    expect((await request).response?.status).toBe(401);
    expect(to(ME)).toHaveLength(1);
  });

  it('does not send a request that was waiting for a renewal when the person signed out', async () => {
    const renewal = delayed();
    const { to } = fakeServer({ [REFRESH]: [renewal.answer], [LOGOUT]: [noContent] });
    const session = await signedIn();
    later(900_000);
    const request = getMe({ client: session.client });
    await settle();
    await session.signOut();
    await renewal.send(json(tokens('access-2', REFRESH_2)));

    expect((await request).response).toBeUndefined();
    expect(to(ME)).toHaveLength(0);
  });

  it('sends nothing without a session', async () => {
    const { sent } = fakeServer({});
    const session = new Session(BASE_URL);
    await session.restore();
    await session.check();
    const { response } = await getMe({ client: session.client });

    expect(response).toBeUndefined();
    expect(sent).toHaveLength(0);
  });

  it('remembers the demo after a renewal and after the app closes', async () => {
    fakeServer({ [REFRESH]: [json(tokens('access-2', REFRESH_2))], [ME]: [noAnswer] });
    const session = new Session(BASE_URL);
    await session.start(tokens('access-1', REFRESH_1), Date.now(), true);
    later(900_000);
    await session.check();
    const reopened = new Session(BASE_URL);
    await reopened.restore();

    expect(stored()?.refreshToken).toBe(REFRESH_2);
    expect(reopened.getState()).toMatchObject({ status: 'signedIn', demo: true, profile: null });
  });

  it('keeps the newest profile when an older answer arrives late', async () => {
    const late = delayed();
    fakeServer({ [ME]: [late.answer, json({ demo: false, name: 'New' })] });
    const session = await signedIn();
    const first = session.check();
    await session.check();
    await late.send(json({ demo: false, name: 'Old' }));
    await first;

    expect(session.getState()).toMatchObject({ profile: { name: 'New' } });
  });

  it('does not give the profile of one account to the next one', async () => {
    const late = delayed();
    fakeServer({ [ME]: [late.answer], [LOGOUT]: [noContent] });
    const session = await signedIn();
    const check = session.check();
    await settle();
    await session.signOut();
    await session.start(tokens('access-other', REFRESH_2), Date.now(), false);
    await late.send(json({ demo: false, name: 'Previous' }));
    await check;

    expect(session.getState()).toMatchObject({ status: 'signedIn', profile: null });
  });

  it('accepts the notice with tokens newer than the acceptance', async () => {
    const old = delayed();
    const REFRESH_3 = `app_rt_${'3'.repeat(43)}`;
    const { to } = fakeServer({
      [ME]: [problem(401), profile],
      [REFRESH]: [old.answer, json(tokens('access-3', REFRESH_3))],
      [ACCEPT]: [noContent],
    });
    const session = await signedIn();
    const check = session.check();
    await settle();
    const accepted = session.acceptNotice('2');
    await settle();
    await old.send(json(tokens('access-2', REFRESH_2)));

    await expect(accepted).resolves.toBe('accepted');
    await check;
    expect(to(REFRESH).map(({ body }) => body)).toEqual([{ refreshToken: REFRESH_1 }, { refreshToken: REFRESH_2 }]);
    expect(stored()?.refreshToken).toBe(REFRESH_3);
  });

  it('says that the account was deleted even if another request noticed the end first', async () => {
    const deletion = delayed();
    fakeServer({ [DELETE]: [deletion.answer], [ME]: [problem(401)], [REFRESH]: [problem(401)] });
    const session = await signedIn();
    const deleted = session.deleteAccount('p'.repeat(43));
    await settle();
    await session.check();
    expect(session.getState()).toEqual({ status: 'signedOut', reason: 'ended' });
    await deletion.send(noContent);

    await expect(deleted).resolves.toBe('deleted');
    expect(session.getState()).toEqual({ status: 'signedOut', reason: 'deleted' });
  });

  it('does not close the next session when an old deletion ends', async () => {
    const deletion = delayed();
    fakeServer({ [DELETE]: [deletion.answer], [LOGOUT]: [noContent] });
    const session = await signedIn();
    const deleted = session.deleteAccount('p'.repeat(43));
    await settle();
    await session.signOut();
    await session.start(tokens('access-other', REFRESH_2), Date.now(), false);
    await deletion.send(noContent);
    await deleted;

    expect(session.getState()).toMatchObject({ status: 'signedIn' });
    expect(stored()?.refreshToken).toBe(REFRESH_2);
  });

  describe('deletion without an answer', () => {
    const PERMISSION = 'p'.repeat(43);
    const ended = { [REFRESH]: [problem(401)] };

    it('explains it even if another request noticed the end first', async () => {
      const deletion = delayed();
      fakeServer({ [DELETE]: [deletion.answer], [ME]: [problem(401)], ...ended });
      const session = await signedIn();
      const deleted = session.deleteAccount(PERMISSION);
      await settle();
      await session.check();
      await deletion.send(problem(500));
      await deleted;

      expect(session.getState()).toEqual({ status: 'signedOut', reason: 'maybeDeleted' });
    });

    it.each([
      ['the permission expired', [problem(401)], async (session: Session) => void (await session.deleteAccount(PERMISSION))],
      ['the profile is still there', [profile, problem(401)], (session: Session) => session.check()],
    ])('is forgotten when %s, because the account exists', async (_, me, proof) => {
      fakeServer({ [DELETE]: [noAnswer, problem(403)], [ME]: me, ...ended });
      const session = await signedIn();
      await session.deleteAccount(PERMISSION);
      await proof(session);
      while (session.getState().status === 'signedIn') {
        await session.check();
      }

      expect(session.getState()).toEqual({ status: 'signedOut', reason: 'ended' });
    });

    it('does not count a request that the server refused', async () => {
      fakeServer({ [DELETE]: [problem(429)], [ME]: [problem(401)], ...ended });
      const session = await signedIn();
      await session.deleteAccount(PERMISSION);
      await session.check();

      expect(session.getState()).toEqual({ status: 'signedOut', reason: 'ended' });
    });

    it('does not count a request that never left', async () => {
      const { to } = fakeServer({ ...ended });
      const session = await signedIn();
      later(900_000);
      await session.deleteAccount(PERMISSION);

      expect(to(DELETE)).toHaveLength(0);
      expect(session.getState()).toEqual({ status: 'signedOut', reason: 'ended' });
    });
  });
});
