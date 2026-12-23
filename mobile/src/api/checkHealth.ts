import { getHealth } from './generated';
import { createClient } from './generated/client';

export type HealthResult = 'available' | 'unavailable' | 'unreachable';

/** The free hosting takes about a minute to wake up. */
const TIMEOUT_MS = 90_000;

export async function checkHealth(
  baseUrl: string,
  cancelled: AbortSignal,
  timeoutMs = TIMEOUT_MS,
): Promise<HealthResult> {
  const request = new AbortController();
  const abort = () => request.abort();
  const timer = setTimeout(abort, timeoutMs);
  cancelled.addEventListener('abort', abort);
  if (cancelled.aborted) {
    abort();
  }
  try {
    const { data, response } = await getHealth({
      client: createClient({ baseUrl }),
      signal: request.signal,
    });
    // Without data, a successful response was cut off before it finished.
    if (!response || (response.ok && data === undefined)) {
      return 'unreachable';
    }
    return response.status === 200 && data?.status === 'UP' ? 'available' : 'unavailable';
  } catch {
    return 'unreachable';
  } finally {
    clearTimeout(timer);
    cancelled.removeEventListener('abort', abort);
  }
}
