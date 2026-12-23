/**
 * Every link from outside opens the app at its start, without its path or its parameters: a link
 * never signs in or runs an action (ADR 0010). The return of the login does not come through here,
 * because the browser session that opened it receives it.
 */
export function redirectSystemPath(): string {
  return '/';
}
