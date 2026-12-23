import { resolveBaseUrl } from './baseUrl';

const expoHost = '192.0.2.10:8081';

describe('resolveBaseUrl', () => {
  it('uses the computer that runs Expo during development', () => {
    expect(resolveBaseUrl({ configured: undefined, expoHost, development: true })).toBe('http://192.0.2.10:8080');
  });

  it('prefers the configured address and removes the final slash', () => {
    expect(resolveBaseUrl({ configured: ' https://api.example.com/ ', expoHost, development: true })).toBe(
      'https://api.example.com',
    );
  });

  it.each([undefined, '', 'http://api.example.com', 'api.example.com'])(
    'rejects %p outside development',
    (configured) => {
      expect(resolveBaseUrl({ configured, expoHost, development: false })).toBeNull();
    },
  );

  it('accepts HTTPS outside development', () => {
    expect(
      resolveBaseUrl({ configured: 'https://api.example.com', expoHost: undefined, development: false }),
    ).toBe('https://api.example.com');
  });
});
