import { useRouter } from 'expo-router';
import { useCallback } from 'react';

/** To the previous screen, or to the start if there is none. */
export function useGoBack(): () => void {
  const router = useRouter();
  return useCallback(() => (router.canGoBack() ? router.back() : router.replace('/')), [router]);
}
