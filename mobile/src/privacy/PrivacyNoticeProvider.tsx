import { createContext, use, useCallback, useMemo, useRef, useState, type ReactNode } from 'react';

import { callApi } from '../api/callApi';
import { checkHealth } from '../api/checkHealth';
import { getPrivacyNotice, type PrivacyNotice } from '../api/generated';
import { createClient } from '../api/generated/client';

export type NoticeFailure = 'offline' | 'unavailable';

interface PrivacyNoticeValue {
  /** The last one that loaded, which is the one that the app shows. */
  notice: PrivacyNotice | null;
  failure: NoticeFailure | null;
  /** Wakes up the server and reads the current notice. Simultaneous calls share one request. */
  load: () => Promise<PrivacyNotice | NoticeFailure>;
}

const PrivacyNoticeContext = createContext<PrivacyNoticeValue | null>(null);

async function request(baseUrl: string): Promise<PrivacyNotice | NoticeFailure> {
  const health = await checkHealth(baseUrl, new AbortController().signal);
  if (health !== 'available') {
    return health === 'unreachable' ? 'offline' : 'unavailable';
  }
  const result = await callApi((signal) => getPrivacyNotice({ client: createClient({ baseUrl }), signal }));
  if (result.kind === 'ok') {
    return result.data.version && result.data.content ? result.data : 'unavailable';
  }
  return result.kind === 'no-answer' ? 'offline' : 'unavailable';
}

export function PrivacyNoticeProvider({ baseUrl, children }: { baseUrl: string; children: ReactNode }) {
  const [notice, setNotice] = useState<PrivacyNotice | null>(null);
  const [failure, setFailure] = useState<NoticeFailure | null>(null);
  const pending = useRef<Promise<PrivacyNotice | NoticeFailure> | null>(null);

  const load = useCallback(() => {
    setFailure(null);
    pending.current ??= request(baseUrl).then((result) => {
      pending.current = null;
      if (typeof result === 'string') {
        setFailure(result);
      } else {
        setNotice(result);
      }
      return result;
    });
    return pending.current;
  }, [baseUrl]);

  const value = useMemo(() => ({ notice, failure, load }), [notice, failure, load]);
  return <PrivacyNoticeContext value={value}>{children}</PrivacyNoticeContext>;
}

export function usePrivacyNotice(): PrivacyNoticeValue {
  const value = use(PrivacyNoticeContext);
  if (!value) {
    throw new Error('PrivacyNoticeProvider is missing');
  }
  return value;
}
