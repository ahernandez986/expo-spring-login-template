import CircleAlert from 'lucide-react-native/icons/circle-alert';
import WifiOff from 'lucide-react-native/icons/wifi-off';

export const CONNECTION_MESSAGES = {
  offline: {
    icon: WifiOff,
    title: 'Sin conexión con el servidor',
    detail: 'No pudimos comunicarnos con el servidor. Revisa tu conexión o intenta más tarde.',
  },
  unavailable: {
    icon: CircleAlert,
    title: 'Servidor no disponible',
    detail: 'El servidor respondió, pero no puede atenderte ahora. Intenta de nuevo en unos minutos.',
  },
} as const;
