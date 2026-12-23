import { useCallback, useEffect, useRef, useState } from 'react';

import { reauthenticate, type ReauthenticationFailure } from '../session/reauthenticate';
import type { Session } from '../session/session';

type Permission = { permission: string; expiresAt: number };

export type DeletionState =
  | { step: 'explain'; message: 'cancelled' | 'expired' | null }
  | { step: 'connecting' | 'browser' | 'finishing' | 'deleting' }
  | { step: 'failed'; failure: ReauthenticationFailure }
  | ({ step: 'confirm' } & Permission)
  /** The same permission tells whether the account was deleted. */
  | ({ step: 'notDeleted'; reason: 'offline' | 'unavailable' } & Permission);

export function useDeleteAccount(baseUrl: string, session: Session) {
  const [state, setState] = useState<DeletionState>({ step: 'explain', message: null });
  const busy = useRef(false);
  const open = useRef(true);

  useEffect(() => {
    open.current = true;
    return () => {
      open.current = false;
    };
  }, []);

  const expiresAt = state.step === 'confirm' ? state.expiresAt : null;
  useEffect(() => {
    if (expiresAt === null) {
      return;
    }
    const timer = setTimeout(
      () => setState({ step: 'explain', message: 'expired' }),
      Math.max(0, expiresAt - Date.now()),
    );
    return () => clearTimeout(timer);
  }, [expiresAt]);

  const confirmIdentity = useCallback(async () => {
    if (busy.current) {
      return;
    }
    busy.current = true;
    setState({ step: 'connecting' });
    const result = await reauthenticate(baseUrl, session, {
      onBrowser: () => {
        setState({ step: 'browser' });
        return open.current;
      },
      onReturn: () => setState({ step: 'finishing' }),
    }).catch((): ReauthenticationFailure => ({ reason: 'failed' }));
    busy.current = false;
    if (!('reason' in result)) {
      setState({ step: 'confirm', ...result });
    } else if (result.reason === 'cancelled') {
      setState({ step: 'explain', message: 'cancelled' });
    } else {
      setState({ step: 'failed', failure: result });
    }
  }, [baseUrl, session]);

  const remove = useCallback(
    async ({ permission, expiresAt }: Permission) => {
      if (busy.current) {
        return;
      }
      busy.current = true;
      setState({ step: 'deleting' });
      const result = await session.deleteAccount(permission);
      busy.current = false;
      if (result === 'permissionExpired') {
        setState({ step: 'explain', message: 'expired' });
      } else if (result !== 'deleted') {
        setState({ step: 'notDeleted', reason: result, permission, expiresAt });
      }
    },
    [session],
  );

  const reset = useCallback(() => setState({ step: 'explain', message: null }), []);

  return { state, confirmIdentity, remove, reset };
}
