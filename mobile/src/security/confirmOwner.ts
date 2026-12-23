import { SecurityLevel, authenticateAsync, getEnrolledLevelAsync } from 'expo-local-authentication';

/** iOS closed the question, for example because of a call. */
const INTERRUPTED = ['system_cancel', 'app_cancel'];

/**
 * Asks for the passcode of the device, before an action that whoever finds the phone unlocked should
 * not do. Only the phone checks it, so it does not stop someone with a stolen token.
 * Expo Go does not offer Face ID. A device without a passcode has nothing to ask, and blocking it
 * would leave its owner unable to throw an intruder out.
 */
export async function confirmOwner(
  promptMessage: string,
): Promise<'confirmed' | 'cancelled' | 'interrupted' | 'failed'> {
  try {
    if ((await getEnrolledLevelAsync()) === SecurityLevel.NONE) {
      return 'confirmed';
    }
    const result = await authenticateAsync({ promptMessage, cancelLabel: 'Cancelar' });
    if (result.success) {
      return 'confirmed';
    }
    if (result.error === 'user_cancel') {
      return 'cancelled';
    }
    return INTERRUPTED.includes(result.error) ? 'interrupted' : 'failed';
  } catch {
    return 'failed';
  }
}
