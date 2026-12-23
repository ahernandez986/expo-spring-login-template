import type { LucideIcon } from 'lucide-react-native';
import CircleAlert from 'lucide-react-native/icons/circle-alert';
import Clock from 'lucide-react-native/icons/clock';
import UserRoundX from 'lucide-react-native/icons/user-round-x';

import type { SignInFailure } from '../session/signIn';
import { CONNECTION_MESSAGES } from '../ui/connectionMessages';

export interface FailureMessage {
  icon: LucideIcon;
  title: string;
  detail: string;
  /** Whether trying the same again right away can work. */
  retry: boolean;
}

/** "10 minutos" or "3 horas", rounded up so nobody comes back too early. */
export function waitingTime(seconds: number | null): string {
  if (!seconds) {
    return 'unos minutos';
  }
  const minutes = Math.ceil(seconds / 60);
  if (minutes < 60) {
    return minutes === 1 ? '1 minuto' : `${minutes} minutos`;
  }
  const hours = Math.ceil(minutes / 60);
  return hours === 1 ? '1 hora' : `${hours} horas`;
}

/** A cancelled login is not an error: the welcome screen explains it. */
export function describeFailure(failure: Exclude<SignInFailure, { reason: 'cancelled' }>): FailureMessage {
  switch (failure.reason) {
    case 'offline':
    case 'unavailable':
      return { ...CONNECTION_MESSAGES[failure.reason], retry: true };
    case 'unauthorized':
      return {
        icon: UserRoundX,
        title: 'Esta cuenta no tiene acceso',
        detail:
          'Por ahora solo entran las cuentas que autorizó el responsable de la app. No guardamos tus datos. Puedes probar el demo sin cuenta.',
        retry: false,
      };
    case 'expired':
      return {
        icon: Clock,
        title: 'El inicio de sesión venció',
        detail: 'Pasó demasiado tiempo desde que entraste con Google. Inténtalo de nuevo.',
        retry: true,
      };
    case 'failed':
      return {
        icon: CircleAlert,
        title: 'No pudimos iniciar tu sesión',
        detail: 'Algo falló al entrar. Inténtalo de nuevo.',
        retry: true,
      };
    case 'tooMany':
      return {
        icon: Clock,
        title: 'Demasiados intentos',
        detail: `Por seguridad, espera ${waitingTime(failure.wait)} antes de intentarlo de nuevo.`,
        retry: false,
      };
    case 'demoFull':
      return {
        icon: Clock,
        title: 'El demo está lleno',
        detail: `Todos los lugares están ocupados. Intenta de nuevo en ${waitingTime(failure.wait)}.`,
        retry: false,
      };
  }
}
