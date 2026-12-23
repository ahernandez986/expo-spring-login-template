export type ApiResult<T> =
  | { kind: 'ok'; data: T }
  | { kind: 'error'; status: number; /** Seconds. */ retryAfter: number | null }
  /** Nothing, or a response that was cut off. The server may have done the work anyway. */
  | { kind: 'no-answer' };

const TIMEOUT_MS = 30_000;

/** Runs an operation of the generated client with a time limit. It never throws. */
export async function callApi<T>(
  operation: (signal: AbortSignal) => Promise<{ data?: T; response?: Response }>,
  timeoutMs = TIMEOUT_MS,
): Promise<ApiResult<T>> {
  const request = new AbortController();
  const timer = setTimeout(() => request.abort(), timeoutMs);
  try {
    const { data, response } = await operation(request.signal);
    if (!response || (response.ok && data === undefined)) {
      return { kind: 'no-answer' };
    }
    if (response.ok) {
      return { kind: 'ok', data: data as T };
    }
    const seconds = Number(response.headers.get('Retry-After') ?? NaN);
    return { kind: 'error', status: response.status, retryAfter: seconds > 0 ? seconds : null };
  } catch {
    return { kind: 'no-answer' };
  } finally {
    clearTimeout(timer);
  }
}
