/** An iPhone Keychain in memory. Jest uses it in every test. */
export const items = new Map<string, string>();

export const WHEN_UNLOCKED_THIS_DEVICE_ONLY = 'WHEN_UNLOCKED_THIS_DEVICE_ONLY';

export const getItemAsync = jest.fn(async (key: string) => items.get(key) ?? null);

export const setItemAsync = jest.fn(async (key: string, value: string) => void items.set(key, value));

export const deleteItemAsync = jest.fn(async (key: string) => void items.delete(key));
