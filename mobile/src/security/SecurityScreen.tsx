import CircleAlert from 'lucide-react-native/icons/circle-alert';
import Smartphone from 'lucide-react-native/icons/smartphone';
import { useState } from 'react';
import { Alert, Pressable, ScrollView, StyleSheet, Text, View } from 'react-native';

import type { SecurityEvent, Session as DeviceSession } from '../api/generated';
import { DemoBanner } from '../session/DemoBanner';
import type { Session } from '../session/session';
import { useDemo } from '../session/SessionProvider';
import { colors, iconBox, minTouchTarget, radius, spacing, typography } from '../theme/tokens';
import { BackButton } from '../ui/BackButton';
import { Banner } from '../ui/Banner';
import { Button } from '../ui/Button';
import { Card, cardDivider } from '../ui/Card';
import { CONNECTION_MESSAGES } from '../ui/connectionMessages';
import { ConnectingView } from '../ui/ConnectingView';
import { DangerTextButton } from '../ui/DangerTextButton';
import { recentDate, timeAgo } from '../ui/dates';
import { Screen } from '../ui/Screen';
import { StatusView } from '../ui/StatusView';
import { useLargeText } from '../ui/useLargeText';
import { SLOW_MESSAGE, useSlow } from '../ui/useSlow';
import { describeEvent } from './events';
import { useSecurity } from './useSecurity';

const FIRST_EVENTS = 10;
const PASSCODE = 'Si este dispositivo tiene código de desbloqueo, te lo pediremos.';

interface Props {
  session: Session;
  onBack: () => void;
  onDeleteAccount: () => void;
}

export function SecurityScreen({ session, onBack, onDeleteAccount }: Props) {
  const demo = useDemo();
  const { data, failure, message, closing, retry, close } = useSecurity(session);
  const slow = useSlow(closing !== null);

  const confirmOne = (one: DeviceSession) =>
    confirm(`¿Cerrar la sesión de ${one.deviceName}?`, `Para volver a usar la app ahí, habrá que entrar de nuevo. ${PASSCODE}`, () =>
      close(one),
    );
  const confirmOthers = () =>
    confirm('¿Cerrar las demás sesiones?', `Solo quedará abierta la de este dispositivo. ${PASSCODE}`, () => close());

  return (
    <Screen>
      <DemoBanner />
      <BackButton onPress={onBack} />
      {data ? (
        <>
          {/* Outside the scroll, so that it is seen from the last button too. */}
          <View style={styles.banner}>
            <Banner message={message ?? (slow ? { text: SLOW_MESSAGE } : null)} />
          </View>
          <ScrollView contentContainerStyle={styles.content}>
            <Text accessibilityRole="header" style={styles.title}>
              Seguridad
            </Text>
            <Sessions
              closing={closing}
              onClose={confirmOne}
              onCloseOthers={confirmOthers}
              sessions={data.sessions}
            />
            <Activity events={data.events} />
            {!demo && <DangerTextButton label="Borrar mi cuenta" onPress={onDeleteAccount} />}
          </ScrollView>
        </>
      ) : failure ? (
        <StatusView tone="danger" {...CONNECTION_MESSAGES[failure]}>
          <Button label="Reintentar" onPress={retry} />
          {!demo && <DangerTextButton label="Borrar mi cuenta" onPress={onDeleteAccount} />}
        </StatusView>
      ) : (
        <ConnectingView />
      )}
    </Screen>
  );
}

function confirm(title: string, detail: string, action: () => Promise<void>) {
  Alert.alert(title, detail, [
    { text: 'Cancelar', style: 'cancel' },
    { text: 'Cerrar', style: 'destructive', onPress: () => void action() },
  ]);
}

interface SessionsProps {
  sessions: DeviceSession[];
  closing: string | null;
  onClose: (session: DeviceSession) => void;
  onCloseOthers: () => void;
}

function Sessions({ sessions, closing, onClose, onCloseOthers }: SessionsProps) {
  const largeText = useLargeText();
  const disabled = closing !== null;
  return (
    <Card title="Sesiones activas">
      {sessions.map((session, index) => (
        <View key={session.id} style={[styles.row, largeText && styles.stacked, index > 0 && cardDivider]}>
          <Smartphone color={session.current ? colors.primary : colors.textMuted} size={22} strokeWidth={2} />
          <View accessible style={!largeText && styles.rowText}>
            <Text style={styles.device}>{session.deviceName}</Text>
            <Text style={styles.detail}>
              {session.current ? 'Este dispositivo · activo ahora' : `Último uso ${timeAgo(session.lastUsedAt)}`}
            </Text>
          </View>
          {!session.current && (
            <Pressable
              accessibilityLabel={`Cerrar la sesión de ${session.deviceName}`}
              accessibilityRole="button"
              accessibilityState={{ disabled }}
              disabled={disabled}
              hitSlop={(minTouchTarget - iconBox.medium) / 2}
              onPress={() => onClose(session)}
              style={({ pressed }) => [styles.close, pressed && styles.closePressed, disabled && styles.disabled]}
            >
              <Text style={styles.closeText}>{closing === session.id ? 'Cerrando…' : 'Cerrar'}</Text>
            </Pressable>
          )}
        </View>
      ))}
      {sessions.some(({ current }) => !current) && (
        <View style={styles.cardAction}>
          <Button
            compact
            disabled={disabled}
            kind="secondaryDanger"
            label={closing === 'others' ? 'Cerrando…' : 'Cerrar las demás sesiones'}
            onPress={onCloseOthers}
          />
        </View>
      )}
    </Card>
  );
}

function Activity({ events }: { events: SecurityEvent[] }) {
  const largeText = useLargeText();
  const [all, setAll] = useState(false);
  const shown = all ? events : events.slice(0, FIRST_EVENTS);
  return (
    <Card title="Actividad reciente">
      {events.length === 0 && <Text style={[styles.detail, styles.empty]}>Aún no hay actividad.</Text>}
      {shown.map((event, index) => {
        const { text, alert } = describeEvent(event);
        return (
          <View accessible key={event.id} style={[styles.row, largeText && styles.stacked, index > 0 && cardDivider]}>
            {alert && <CircleAlert color={colors.danger} size={18} strokeWidth={2} />}
            <Text style={[styles.event, !largeText && styles.rowText, alert && styles.alert]}>{text}</Text>
            <Text style={styles.date}>{recentDate(event.occurredAt)}</Text>
          </View>
        );
      })}
      {shown.length < events.length && (
        <View style={styles.cardAction}>
          <Button compact kind="secondary" label="Ver más actividad" onPress={() => setAll(true)} />
        </View>
      )}
    </Card>
  );
}

const styles = StyleSheet.create({
  banner: { paddingHorizontal: spacing.large },
  content: { gap: spacing.medium, padding: spacing.large },
  title: { ...typography.title, color: colors.text },
  row: { alignItems: 'center', flexDirection: 'row', gap: spacing.compact, paddingVertical: spacing.compact },
  stacked: { alignItems: 'flex-start', flexDirection: 'column', gap: spacing.tiny },
  rowText: { flex: 1 },
  device: { ...typography.bodyStrong, color: colors.text },
  detail: { ...typography.small, color: colors.textMuted },
  empty: { paddingVertical: spacing.compact },
  close: {
    alignItems: 'center',
    borderColor: colors.buttonBorder,
    borderRadius: radius.control,
    borderWidth: 1,
    justifyContent: 'center',
    minHeight: iconBox.medium,
    paddingHorizontal: spacing.compact,
  },
  closePressed: { backgroundColor: colors.neutralSoft },
  disabled: { opacity: 0.5 },
  closeText: { ...typography.label, color: colors.danger },
  cardAction: { paddingBottom: spacing.compact, paddingTop: spacing.tiny },
  event: { ...typography.description, color: colors.text },
  alert: { color: colors.danger, fontWeight: '600' },
  date: { ...typography.small, color: colors.textMuted },
});
