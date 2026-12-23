import { callApi } from './callApi';

const answer = (status: number, headers: Record<string, string> = {}) => new Response(null, { status, headers });

describe('callApi', () => {
  it('returns the data of a successful response', async () => {
    await expect(callApi(async () => ({ data: 'text', response: answer(200) }))).resolves.toEqual({
      kind: 'ok',
      data: 'text',
    });
  });

  it.each([
    ['30', 30],
    ['', null],
    ['soon', null],
    ['-5', null],
  ])('reads a Retry-After of %p as %p', async (header, retryAfter) => {
    const response = answer(429, { 'Retry-After': header });

    await expect(callApi(async () => ({ response }))).resolves.toEqual({ kind: 'error', status: 429, retryAfter });
  });

  it('tells a response that was cut off from a successful one', async () => {
    await expect(callApi(async () => ({ response: answer(200) }))).resolves.toEqual({ kind: 'no-answer' });
    await expect(callApi(async () => ({}))).resolves.toEqual({ kind: 'no-answer' });
  });

  it('stops waiting after the limit', async () => {
    const result = callApi(
      (signal) => new Promise((_, reject) => signal.addEventListener('abort', () => reject(new Error('aborted')))),
      10,
    );

    await expect(result).resolves.toEqual({ kind: 'no-answer' });
  });
});
