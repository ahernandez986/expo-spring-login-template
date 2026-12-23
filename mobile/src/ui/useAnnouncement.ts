import { useEffect } from 'react';
import { AccessibilityInfo } from 'react-native';

/** Tells VoiceOver about a change that nobody touched. */
export function useAnnouncement(message: string | null) {
  useEffect(() => {
    if (message) {
      // Queued, because the button that had the focus may have just disappeared.
      AccessibilityInfo.announceForAccessibilityWithOptions(message, { queue: true });
    }
  }, [message]);
}
