import * as Crypto from 'expo-crypto';

import { challengeOf, randomValue } from './pkce';

describe('pkce', () => {
  it('matches the example of RFC 7636', async () => {
    await expect(challengeOf('dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk')).resolves.toBe(
      'E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM',
    );
  });

  it('keeps every bit', async () => {
    jest.spyOn(Crypto, 'getRandomBytesAsync').mockResolvedValue(new Uint8Array(32).fill(255));

    await expect(randomValue()).resolves.toBe(Buffer.alloc(32, 255).toString('base64url'));
    jest.restoreAllMocks();
  });

  it('uses 256 random bits that are safe in an address', async () => {
    const values = await Promise.all(Array.from({ length: 50 }, randomValue));

    expect(new Set(values).size).toBe(50);
    values.forEach((value) => expect(value).toMatch(/^[A-Za-z0-9_-]{43}$/));
  });
});
