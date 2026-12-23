import { useCallback, useRef, useState } from 'react';

import { usePrivacyNotice } from '../privacy/PrivacyNoticeProvider';
import type { Session } from '../session/session';
import { signInToDemo, signInWithGoogle, type SignInFailure, type SignInResult } from '../session/signIn';

export type SignInMethod = 'google' | 'demo';

export type SignInState =
  | { step: 'idle' }
  | { step: 'connecting' | 'browser' | 'finishing'; method: SignInMethod }
  | { step: 'failed'; method: SignInMethod; failure: SignInFailure }
  /** The notice is not the one that the screen offered, so the person must see it before accepting. */
  | { step: 'noticeChanged' };

export function useSignIn(baseUrl: string, session: Session) {
  const { notice: shown, load } = usePrivacyNotice();
  const [state, setState] = useState<SignInState>({ step: 'idle' });
  const busy = useRef(false);
  /** A cancelled attempt may still get answers, which no longer count. */
  const attempts = useRef(0);

  const signIn = useCallback(
    async (method: SignInMethod) => {
      if (busy.current) {
        return;
      }
      busy.current = true;
      const number = ++attempts.current;
      setState({ step: 'connecting', method });

      const attempt = async (): Promise<SignInResult | 'cancelled' | 'noticeChanged'> => {
        // The server is awake after this, so the login code does not expire while it starts.
        const current = await load();
        if (attempts.current !== number) {
          return 'cancelled';
        }
        if (typeof current === 'string') {
          return { reason: current };
        }
        if (method === 'demo') {
          setState({ step: 'finishing', method });
          return signInToDemo(baseUrl);
        }
        if (shown && shown.version !== current.version) {
          return 'noticeChanged';
        }
        setState({ step: 'browser', method });
        return signInWithGoogle(baseUrl, current.version, () => setState({ step: 'finishing', method }));
      };

      const result = await attempt().catch((): SignInFailure => ({ reason: 'failed' }));
      if (result === 'cancelled') {
        return;
      }
      if (result === 'noticeChanged') {
        busy.current = false;
        setState({ step: 'noticeChanged' });
        return;
      }
      const failure: SignInFailure | null =
        'reason' in result
          ? result
          : (await session.start(result.tokens, result.requestedAt, method === 'demo'))
            ? null
            : { reason: 'unavailable' };
      busy.current = false;
      if (failure) {
        setState({ step: 'failed', method, failure });
      }
    },
    [baseUrl, load, session, shown],
  );

  /** Goes back to the start. Only while the server wakes up can it stop an attempt. */
  const reset = useCallback(() => {
    attempts.current += 1;
    busy.current = false;
    setState({ step: 'idle' });
  }, []);

  return { state, signIn, reset };
}
