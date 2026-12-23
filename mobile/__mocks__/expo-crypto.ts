import { createHash, randomBytes, type BinaryToTextEncoding } from 'node:crypto';

/** The real operations, made by Node instead of the phone. */
export const CryptoDigestAlgorithm = { SHA256: 'SHA-256' };

export const CryptoEncoding = { BASE64: 'base64' };

export const getRandomBytesAsync = async (size: number) => new Uint8Array(randomBytes(size));

export const digestStringAsync = async (
  algorithm: string,
  data: string,
  { encoding }: { encoding: BinaryToTextEncoding },
) => createHash(algorithm.replace('-', '')).update(data).digest(encoding);
