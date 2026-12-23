import { useEffect } from 'react';

import { useSession, useSessionState } from '../session/SessionProvider';
import { usePrivacyNotice } from './PrivacyNoticeProvider';

/**
 * Compares the accepted version with the current one each time that the profile is read, so the
 * person sees the new notice before a request is rejected. The demo does not accept any.
 */
export function useNoticeCheck(): void {
  const session = useSession();
  const state = useSessionState();
  const { load } = usePrivacyNotice();
  const profile = state.status === 'signedIn' ? state.profile : null;

  useEffect(() => {
    if (!session || !profile || profile.demo) {
      return;
    }
    let current = true;
    void load().then((notice) => {
      // Without the notice, the server still rejects whatever needs it.
      if (current && typeof notice !== 'string') {
        session.setNoticeOutdated(notice.version !== profile.privacyNotice?.version);
      }
    });
    return () => {
      current = false;
    };
  }, [load, profile, session]);
}
