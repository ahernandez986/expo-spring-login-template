import { checkHealth } from './checkHealth';

const BASE_URL = 'https://api.example.com';
const HEALTH_TYPE = 'application/vnd.spring-boot.actuator.v3+json';

function respondWith(status: number, contentType: string, body: string) {
  return jest
    .spyOn(globalThis, 'fetch')
    .mockResolvedValue(new Response(body, { status, headers: { 'Content-Type': contentType } }));
}

/** A server that never answers: the request ends only when it is aborted. */
function neverRespond() {
  return jest.spyOn(globalThis, 'fetch').mockImplementation(
    (input) =>
      new Promise((_, reject) => {
        const { signal } = input as Request;
        const fail = () => reject(new Error('aborted'));
        if (signal.aborted) {
          fail();
        }
        signal.addEventListener('abort', fail);
      }),
  );
}

describe('checkHealth', () => {
  afterEach(() => jest.restoreAllMocks());

  it('asks for the health operation of the contract', async () => {
    const fetch = respondWith(200, HEALTH_TYPE, '{"status":"UP","groups":["liveness"]}');

    await expect(checkHealth(BASE_URL, new AbortController().signal)).resolves.toBe('available');
    const request = fetch.mock.calls[0]?.[0] as Request;
    expect(request.method).toBe('GET');
    expect(request.url).toBe(`${BASE_URL}/actuator/health`);
  });

  it.each([
    [503, HEALTH_TYPE, '{"status":"DOWN","groups":[]}'],
    [500, 'application/problem+json', '{"title":"Internal Server Error","status":500}'],
    [502, 'text/html', '<html></html>'],
    [200, HEALTH_TYPE, '{"status":"DOWN","groups":[]}'],
  ])('reports %i %s as unavailable', async (status, contentType, body) => {
    respondWith(status, contentType, body);

    await expect(checkHealth(BASE_URL, new AbortController().signal)).resolves.toBe('unavailable');
  });

  it('reports a network error as unreachable', async () => {
    jest.spyOn(globalThis, 'fetch').mockRejectedValue(new TypeError('Network request failed'));

    await expect(checkHealth(BASE_URL, new AbortController().signal)).resolves.toBe('unreachable');
  });

  it('reports a response that is cut off as unreachable', async () => {
    const response = new Response('', { status: 200, headers: { 'Content-Type': HEALTH_TYPE } });
    jest.spyOn(response, 'text').mockRejectedValue(new TypeError('Network request failed'));
    jest.spyOn(globalThis, 'fetch').mockResolvedValue(response);

    await expect(checkHealth(BASE_URL, new AbortController().signal)).resolves.toBe('unreachable');
  });

  it('stops waiting after the timeout', async () => {
    neverRespond();

    await expect(checkHealth(BASE_URL, new AbortController().signal, 10)).resolves.toBe('unreachable');
  });

  it('stops when the caller cancels', async () => {
    neverRespond();
    const cancellation = new AbortController();
    const result = checkHealth(BASE_URL, cancellation.signal);
    cancellation.abort();

    await expect(result).resolves.toBe('unreachable');
  });
});
