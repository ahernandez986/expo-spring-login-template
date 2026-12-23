import { useCallback, useEffect, useRef, useState } from 'react';

import { callApi } from '../api/callApi';
import {
  listSecurityEvents,
  listSessions,
  revokeOtherSessions,
  revokeSession,
  type SecurityEvent,
  type Session as DeviceSession,
} from '../api/generated';
import { SESSION_TIMEOUT_MS, type Session } from '../session/session';
import type { Message } from '../ui/Banner';
import { confirmOwner } from './confirmOwner';

export interface SecurityData {
  sessions: DeviceSession[];
  events: SecurityEvent[];
}

type Failure = 'offline' | 'unavailable';

const NOT_CLOSED = {
  'no-answer': 'El servidor no respondió, así que no sabemos si se cerró. Revisa la lista e inténtalo de nuevo.',
  error: 'El servidor no pudo cerrar la sesión. Inténtalo de nuevo en unos minutos.',
};

const OTHERS_NOT_CLOSED = {
  'no-answer': 'El servidor no respondió, así que no sabemos si se cerraron. Revisa la lista e inténtalo de nuevo.',
  error: 'El servidor no pudo cerrar las demás sesiones. Inténtalo de nuevo en unos minutos.',
};

const NOT_CONFIRMED: Record<'cancelled' | 'interrupted' | 'failed', Message | null> = {
  cancelled: null,
  interrupted: { text: 'La confirmación se interrumpió, así que no cerramos nada.' },
  failed: { text: 'No pudimos confirmar que eres tú, así que no cerramos nada. Inténtalo de nuevo.', failed: true },
};

async function request({ client }: Session): Promise<SecurityData | Failure> {
  const [sessions, events] = await Promise.all([
    callApi((signal) => listSessions({ client, signal }), SESSION_TIMEOUT_MS),
    callApi((signal) => listSecurityEvents({ client, signal }), SESSION_TIMEOUT_MS),
  ]);
  if (sessions.kind === 'ok' && events.kind === 'ok') {
    return { sessions: sessions.data.sessions, events: events.data.events };
  }
  return sessions.kind === 'no-answer' || events.kind === 'no-answer' ? 'offline' : 'unavailable';
}

export function useSecurity(session: Session) {
  const [data, setData] = useState<SecurityData | null>(null);
  const [failure, setFailure] = useState<Failure | null>(null);
  const [message, setMessage] = useState<Message | null>(null);
  /** The id of the session, or `others`. */
  const [closing, setClosing] = useState<string | null>(null);
  const busy = useRef(false);

  const load = useCallback(
    () =>
      request(session).then((result) => {
        if (typeof result === 'string') {
          setFailure(result);
        } else {
          setData(result);
        }
      }),
    [session],
  );

  useEffect(() => void load(), [load]);

  const retry = useCallback(() => {
    setFailure(null);
    void load();
  }, [load]);

  /** Closes that session, or all the others without one, if the phone confirms who asks. */
  const close = useCallback(
    async (one?: DeviceSession) => {
      const id = one?.id;
      if (busy.current) {
        return;
      }
      busy.current = true;
      setMessage(null);
      const owner = await confirmOwner(
        `Confirma que eres tú para cerrar ${one ? `la sesión de ${one.deviceName}` : 'las demás sesiones'}.`,
      );
      if (owner !== 'confirmed') {
        setMessage(NOT_CONFIRMED[owner]);
        busy.current = false;
        return;
      }
      setClosing(id ?? 'others');
      const { client } = session;
      const result = await callApi<unknown>(
        (signal) =>
          id ? revokeSession({ client, path: { id }, signal }) : revokeOtherSessions({ client, signal }),
        SESSION_TIMEOUT_MS,
      );
      // A 404 means that it was already closed.
      const closed = result.kind === 'ok' || (result.kind === 'error' && result.status === 404);
      if (closed) {
        setData(
          (current) =>
            current && {
              ...current,
              sessions: current.sessions.filter((other) => other.current || (id && other.id !== id)),
            },
        );
        setMessage({ text: id ? 'La sesión se cerró.' : 'Las demás sesiones se cerraron.' });
      } else {
        const texts = id ? NOT_CLOSED : OTHERS_NOT_CLOSED;
        setMessage({ text: texts[result.kind === 'error' ? 'error' : 'no-answer'], failed: true });
      }
      await load();
      setClosing(null);
      busy.current = false;
    },
    [load, session],
  );

  return { data, failure, message, closing, retry, close };
}
