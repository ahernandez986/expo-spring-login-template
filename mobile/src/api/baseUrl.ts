import Constants from 'expo-constants';

const LOCAL_API_PORT = 8080;

interface Environment {
  configured: string | undefined;
  /** Computer that runs Expo, such as 192.0.2.10:8081. */
  expoHost: string | undefined;
  development: boolean;
}

/** Returns null if the app has no valid address. Outside development, only HTTPS is accepted. */
export function resolveBaseUrl({ configured, expoHost, development }: Environment): string | null {
  const url = configured?.trim().replace(/\/+$/, '');
  if (url) {
    return (development ? /^https?:\/\//i : /^https:\/\//i).test(url) ? url : null;
  }
  const computer = expoHost?.split(':')[0];
  return development && computer ? `http://${computer}:${LOCAL_API_PORT}` : null;
}

export function getBaseUrl(): string | null {
  return resolveBaseUrl({
    configured: process.env.EXPO_PUBLIC_API_URL,
    expoHost: Constants.expoConfig?.hostUri,
    development: __DEV__,
  });
}
