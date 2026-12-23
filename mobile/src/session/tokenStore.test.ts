import { readdirSync, readFileSync } from 'node:fs';
import { join } from 'node:path';

import * as keychain from '../../__mocks__/expo-secure-store';
import { tokenStore } from './tokenStore';

const TOKENS = { accessToken: 'access', refreshToken: 'refresh', expiresAt: 1000, server: 'https://api.example.com', demo: true };
const LOCKED = new Error('locked');

describe('tokenStore', () => {
  beforeEach(() => {
    keychain.items.clear();
    jest.clearAllMocks();
  });

  it('keeps both tokens together, only for this phone', async () => {
    await tokenStore.save(TOKENS);

    await expect(tokenStore.load()).resolves.toEqual(TOKENS);
    expect(keychain.items.size).toBe(1);
    expect(keychain.setItemAsync).toHaveBeenCalledWith('session', expect.any(String), {
      keychainAccessible: 'WHEN_UNLOCKED_THIS_DEVICE_ONLY',
    });
  });

  it.each(['', 'not json', 'null', '{}', '{"accessToken":"a","refreshToken":"b","expiresAt":1}'])(
    'ignores a damaged item: %p',
    async (value) => {
      keychain.items.set('session', value);

      await expect(tokenStore.load()).resolves.toBeNull();
    },
  );

  it('reads a session saved before the demo mark existed', async () => {
    const { demo: _, ...old } = TOKENS;
    keychain.items.set('session', JSON.stringify(old));

    await expect(tokenStore.load()).resolves.toEqual({ ...old, demo: false });
  });

  it('has no session if the Keychain cannot be read', async () => {
    keychain.getItemAsync.mockRejectedValueOnce(LOCKED);

    await expect(tokenStore.load()).resolves.toBeNull();
  });

  it('forgets the old tokens if the new ones cannot be saved', async () => {
    await tokenStore.save(TOKENS);
    keychain.setItemAsync.mockRejectedValueOnce(LOCKED);
    await tokenStore.save({ ...TOKENS, refreshToken: 'rotated' });

    await expect(tokenStore.load()).resolves.toBeNull();
  });

  it('empties the item if it cannot be deleted', async () => {
    await tokenStore.save(TOKENS);
    keychain.deleteItemAsync.mockRejectedValueOnce(LOCKED);
    await tokenStore.clear();

    await expect(tokenStore.load()).resolves.toBeNull();
  });

  it('does not bring back a session when a slow write ends after the deletion', async () => {
    let write: () => void = () => {};
    keychain.setItemAsync.mockImplementationOnce(async (key, value) => {
      await new Promise<void>((resolve) => (write = resolve));
      keychain.items.set(key, value);
    });
    const saved = tokenStore.save(TOKENS);
    const cleared = tokenStore.clear();
    await Promise.resolve();
    write();
    await Promise.all([saved, cleared]);

    expect(keychain.items.size).toBe(0);
  });
});

describe('storage of the app', () => {
  const root = join(__dirname, '..');
  const sources = readdirSync(root, { recursive: true, encoding: 'utf8' })
    .filter((file) => /\.tsx?$/.test(file) && !/\.test\.tsx?$/.test(file) && !file.startsWith('testing'))
    .map((file) => ({ file: file.replaceAll('\\', '/'), text: readFileSync(join(root, file), 'utf8') }));

  it('never uses a storage without encryption', () => {
    const { dependencies } = JSON.parse(readFileSync(join(root, '../package.json'), 'utf8')) as {
      dependencies: Record<string, string>;
    };
    const plain = /async-storage|expo-sqlite|expo-file-system|react-native-mmkv|\blocalStorage\b/;

    expect(sources.length).toBeGreaterThan(20);
    expect(Object.keys(dependencies).filter((name) => plain.test(name))).toEqual([]);
    expect(sources.filter(({ text }) => plain.test(text)).map(({ file }) => file)).toEqual([]);
  });

  it('only reaches the Keychain through tokenStore', () => {
    const users = sources.filter(({ text }) => text.includes('expo-secure-store')).map(({ file }) => file);

    expect(users).toEqual(['session/tokenStore.ts']);
  });

  it('never writes to the log', () => {
    expect(sources.filter(({ text }) => /\bconsole\./.test(text)).map(({ file }) => file)).toEqual([]);
  });
});
