import { createContext, use, useEffect, useSyncExternalStore, type ReactNode } from 'react';
import { AppState } from 'react-native';

import type { Session, SessionState } from './session';

const never = () => () => {};

const SessionContext = createContext<Session | null>(null);

/** `session` is null if the app has no valid address of the server. */
export function SessionProvider({ session, children }: { session: Session | null; children: ReactNode }) {
  useEffect(() => {
    if (!session) {
      return;
    }
    void session.restore();
    // Notices a session that was closed elsewhere, or a demo that ended, when the person comes back.
    const subscription = AppState.addEventListener('change', (state) => {
      if (state === 'active') {
        void session.check();
      }
    });
    return () => subscription.remove();
  }, [session]);

  const signedIn = useSyncExternalStore(
    session?.subscribe ?? never,
    () => session?.getState().status === 'signedIn',
  );
  useEffect(() => {
    if (signedIn) {
      void session?.check();
    }
  }, [session, signedIn]);

  return <SessionContext value={session}>{children}</SessionContext>;
}

export function useSession(): Session | null {
  return use(SessionContext);
}

const SIGNED_OUT: SessionState = { status: 'signedOut', reason: null };

export function useSessionState(): SessionState {
  const session = useSession();
  return useSyncExternalStore(session?.subscribe ?? never, session?.getState ?? (() => SIGNED_OUT));
}

/** Whether the demo is in use, also before the server answers. */
export function useDemo(): boolean {
  const state = useSessionState();
  return state.status === 'signedIn' && state.demo;
}
