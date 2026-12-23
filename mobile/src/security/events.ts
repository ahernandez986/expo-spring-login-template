import type { SecurityEvent } from '../api/generated';

const NAMES: Record<SecurityEvent['type'], string> = {
  SIGNED_IN: 'Inicio de sesión',
  SIGNED_OUT: 'Cierre de sesión',
  SESSION_REVOKED: 'Sesión revocada',
  REFRESH_REUSE_DETECTED: 'Sesión revocada por reúso',
  EMAIL_REMOVED: 'Acceso retirado',
  REAUTHENTICATED: 'Identidad confirmada',
};

/** A newer server may send types that this version does not know. */
export function describeEvent({ type, deviceName }: SecurityEvent): { text: string; alert: boolean } {
  const name = NAMES[type] ?? 'Otra actividad';
  return { text: deviceName ? `${name} · ${deviceName}` : name, alert: type === 'REFRESH_REUSE_DETECTED' };
}
