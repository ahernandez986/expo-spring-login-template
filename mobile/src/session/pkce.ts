import * as Crypto from 'expo-crypto';

const toBase64Url = (base64: string) => base64.replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');

/** 256 random bits in 43 characters, for the state and the PKCE verifier. */
export async function randomValue(): Promise<string> {
  const bytes = await Crypto.getRandomBytesAsync(32);
  return toBase64Url(btoa(String.fromCharCode(...bytes)));
}

/** The S256 method of RFC 7636. */
export async function challengeOf(verifier: string): Promise<string> {
  return toBase64Url(
    await Crypto.digestStringAsync(Crypto.CryptoDigestAlgorithm.SHA256, verifier, {
      encoding: Crypto.CryptoEncoding.BASE64,
    }),
  );
}
