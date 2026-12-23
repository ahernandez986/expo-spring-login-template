import * as SecureStore from 'expo-secure-store';

export interface SessionTokens {
  accessToken: string;
  refreshToken: string;
  /** Milliseconds since 1970, by the clock of the phone. */
  expiresAt: number;
  /** Address of the server that issued them. No other one may ever receive them. */
  server: string;
  /** Not a secret: it lets the app show the demo banner without network. */
  demo: boolean;
}

const KEY = 'session';

/** Never leaves this phone, not even in a backup restored on another one. */
const OPTIONS: SecureStore.SecureStoreOptions = {
  keychainAccessible: SecureStore.WHEN_UNLOCKED_THIS_DEVICE_ONLY,
};

/** One write at a time, so a session that was just deleted cannot come back. */
let queue: Promise<unknown> = Promise.resolve();

function inOrder<T>(work: () => Promise<T>): Promise<T> {
  const result = queue.then(work);
  queue = result.catch(() => {});
  return result;
}

function parse(value: string | null): SessionTokens | null {
  try {
    const { accessToken, refreshToken, expiresAt, server, demo } = JSON.parse(value ?? '{}') as Partial<SessionTokens>;
    return accessToken && refreshToken && server && typeof expiresAt === 'number'
      ? { accessToken, refreshToken, expiresAt, server, demo: demo === true }
      : null;
  } catch {
    return null;
  }
}

/** The only place that keeps tokens. Both live in one item, so they always belong together. */
export const tokenStore = {
  /** Returns null if there is no session or the Keychain cannot be read. */
  load: () =>
    inOrder(async () => parse(await SecureStore.getItemAsync(KEY, OPTIONS))).catch(() => null),

  /** If it fails, the old tokens go away too: using a rotated one would look like a theft. */
  save: (tokens: SessionTokens) =>
    inOrder(async () => {
      try {
        await SecureStore.setItemAsync(KEY, JSON.stringify(tokens), OPTIONS);
      } catch {
        await SecureStore.deleteItemAsync(KEY, OPTIONS).catch(() => {});
      }
    }),

  /** If the Keychain does not delete the item, leaves it empty. */
  clear: () =>
    inOrder(async () => {
      try {
        await SecureStore.deleteItemAsync(KEY, OPTIONS);
      } catch {
        await SecureStore.setItemAsync(KEY, '', OPTIONS).catch(() => {});
      }
    }),
};
