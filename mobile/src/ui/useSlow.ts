import { useEffect, useState } from 'react';

const SLOW_AFTER_MS = 5_000;

export const SLOW_MESSAGE = 'El servidor está iniciando. Puede tardar cerca de un minuto.';

/** True when `waiting` has lasted long enough to explain why. */
export function useSlow(waiting: boolean): boolean {
  const [slow, setSlow] = useState(false);

  useEffect(() => {
    if (!waiting) {
      return;
    }
    const timer = setTimeout(() => setSlow(true), SLOW_AFTER_MS);
    return () => {
      clearTimeout(timer);
      setSlow(false);
    };
  }, [waiting]);

  return waiting && slow;
}
