import type { LucideIcon } from 'lucide-react-native';
import KeyRound from 'lucide-react-native/icons/key-round';
import Shield from 'lucide-react-native/icons/shield';
import Smartphone from 'lucide-react-native/icons/smartphone';
import UserCheck from 'lucide-react-native/icons/user-check';
import type { ComponentType } from 'react';

interface Identity {
  /** The same as in `app.json`, which cannot read this file. */
  name: string;
  /** An icon or an SVG of your own, drawn over `primary` in the welcome screen. */
  logo: ComponentType<{ color: string; size: number; strokeWidth: number }>;
  /** One sentence under the name in the welcome screen. */
  summary: string;
  /** May be empty. Each title must be different. */
  features: { icon: LucideIcon; title: string; detail: string }[];
}

/** What makes this app the one it is. The colors are in `theme/tokens.ts`. */
export const identity: Identity = {
  name: 'Mi App',
  logo: KeyRound,
  summary: 'Explica aquí qué hace tu app, en una frase.',
  features: [
    { icon: UserCheck, title: 'Acceso solo autorizado', detail: 'Solo entran los correos de la lista.' },
    { icon: Smartphone, title: 'Tus sesiones a la vista', detail: 'Cierra las que no reconozcas.' },
    { icon: Shield, title: 'Sin contraseñas nuevas', detail: 'Entras con tu cuenta de Google.' },
  ],
};
