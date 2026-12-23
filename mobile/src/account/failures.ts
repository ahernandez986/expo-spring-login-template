import CircleAlert from 'lucide-react-native/icons/circle-alert';
import Clock from 'lucide-react-native/icons/clock';
import UserRoundX from 'lucide-react-native/icons/user-round-x';

import type { ReauthenticationFailure } from '../session/reauthenticate';
import { CONNECTION_MESSAGES } from '../ui/connectionMessages';
import { waitingTime, type FailureMessage } from '../welcome/failures';

const SAME = 'Tu cuenta sigue igual.';

/** Why the identity could not be confirmed. */
export function describeFailure(failure: ReauthenticationFailure): FailureMessage {
  switch (failure.reason) {
    case 'offline':
    case 'unavailable': {
      const message = CONNECTION_MESSAGES[failure.reason];
      return { ...message, detail: `${message.detail} ${SAME}`, retry: true };
    }
    case 'unauthorized':
      return {
        icon: UserRoundX,
        title: 'Esa es otra cuenta de Google',
        detail: `Entra con la misma cuenta que usas en la app. ${SAME}`,
        retry: true,
      };
    case 'expired':
      return {
        icon: Clock,
        title: 'La confirmación venció',
        detail: `Pasó demasiado tiempo desde que entraste con Google. ${SAME}`,
        retry: true,
      };
    case 'failed':
    // The screen explains it in a banner.
    case 'cancelled':
      return {
        icon: CircleAlert,
        title: 'No pudimos confirmar tu identidad',
        detail: `Algo falló al entrar con Google. ${SAME}`,
        retry: true,
      };
    case 'tooMany':
      return {
        icon: Clock,
        title: 'Demasiados intentos',
        detail: `Por seguridad, espera ${waitingTime(failure.wait)} antes de intentarlo de nuevo. ${SAME}`,
        retry: false,
      };
  }
}
