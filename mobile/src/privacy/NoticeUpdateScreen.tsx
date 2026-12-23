import FileText from 'lucide-react-native/icons/file-text';
import { useEffect, useState } from 'react';
import { Alert, Pressable, ScrollView, StyleSheet, Text, View } from 'react-native';

import type { Session } from '../session/session';
import { useSessionState } from '../session/SessionProvider';
import { colors, iconBox, minTouchTarget, radius, spacing, typography } from '../theme/tokens';
import { Banner, type Message } from '../ui/Banner';
import { Button } from '../ui/Button';
import { Card } from '../ui/Card';
import { CONNECTION_MESSAGES } from '../ui/connectionMessages';
import { ConnectingView } from '../ui/ConnectingView';
import { DangerTextButton } from '../ui/DangerTextButton';
import { Screen } from '../ui/Screen';
import { StatusView } from '../ui/StatusView';
import { useAnnouncement } from '../ui/useAnnouncement';
import { SLOW_MESSAGE, useSlow } from '../ui/useSlow';
import { usePrivacyNotice } from './PrivacyNoticeProvider';

const MESSAGES = {
  changed: 'El aviso cambió otra vez mientras lo leías. Revisa la nueva versión antes de aceptarla.',
  offline: 'No pudimos guardar tu respuesta. Revisa tu conexión e inténtalo de nuevo.',
  unavailable: 'El servidor no puede atenderte ahora. Inténtalo de nuevo en unos minutos.',
};

interface Props {
  session: Session;
  onOpenNotice: () => void;
  onDeleteAccount: () => void;
}

/** Nothing else opens until the person accepts the current version. */
export function NoticeUpdateScreen({ session, onOpenNotice, onDeleteAccount }: Props) {
  const { notice, failure, load } = usePrivacyNotice();
  const state = useSessionState();
  const [ready, setReady] = useState(false);
  const [saving, setSaving] = useState(false);
  const [message, setMessage] = useState<Message | null>(null);
  /** The version that the person has in front. */
  const [shown, setShown] = useState<string | null>(null);
  const slow = useSlow(saving);
  const profile = state.status === 'signedIn' ? state.profile : null;
  /** Unknown until the profile arrives. */
  const acceptedBefore = profile && Boolean(profile.privacyNotice);

  const title =
    acceptedBefore === false ? 'Acepta el aviso de privacidad' : 'Actualizamos el aviso de privacidad';
  useAnnouncement(ready && notice && !failure ? title : null);

  if (ready && notice && notice.version !== shown) {
    setShown(notice.version);
    if (shown) {
      // It changed on the screen, for example when the person came back to the app.
      setMessage({ text: MESSAGES.changed });
    }
  }

  // The version in memory may be the one that the server just rejected.
  useEffect(() => {
    void load().then(() => setReady(true));
  }, [load]);

  const accept = async (version: string) => {
    setSaving(true);
    setMessage(null);
    const result = await session.acceptNotice(version);
    if (result === 'changed') {
      await load();
    }
    if (result !== 'accepted') {
      setMessage({ text: MESSAGES[result], failed: result !== 'changed' });
      setSaving(false);
    }
  };

  const reject = () =>
    Alert.alert('¿No aceptas el aviso?', `Sin aceptarlo no puedes usar la app. ${consequence(acceptedBefore)}`, [
      { text: 'Cancelar', style: 'cancel' },
      { text: 'Cerrar sesión', onPress: () => void session.signOut() },
      { text: 'Borrar mi cuenta', style: 'destructive', onPress: onDeleteAccount },
    ]);

  if (failure) {
    return (
      <Screen>
        <StatusView tone="danger" {...CONNECTION_MESSAGES[failure]}>
          <Button label="Reintentar" onPress={() => void load()} />
          <Button kind="secondary" label="Cerrar sesión" onPress={() => void session.signOut()} />
          <DangerTextButton label="Borrar mi cuenta" onPress={onDeleteAccount} />
        </StatusView>
      </Screen>
    );
  }
  if (!ready || !notice) {
    return (
      <Screen>
        <ConnectingView />
      </Screen>
    );
  }
  return (
    <Screen>
      <ScrollView contentContainerStyle={styles.content}>
        <View style={styles.explanation}>
          <View style={styles.icon}>
            <FileText color={colors.primary} size={26} strokeWidth={2} />
          </View>
          <Text accessibilityRole="header" style={styles.title}>
            {title}
          </Text>
          <Text style={styles.lead}>Para seguir usando la app, revisa y acepta la versión {notice.version}.</Text>
          <Card>
            <Text style={styles.cardText}>Explica qué datos guardamos, para qué los usamos y cómo borrarlos.</Text>
            <Pressable accessibilityRole="link" onPress={onOpenNotice} style={styles.link}>
              <Text style={styles.linkText}>Leer el aviso completo</Text>
            </Pressable>
          </Card>
        </View>
        <View style={styles.actions}>
          <Banner message={message ?? (slow ? { text: SLOW_MESSAGE } : null)} />
          <Text style={styles.note}>Si no aceptas, cerraremos tu sesión. {consequence(acceptedBefore)}</Text>
          <Button
            disabled={saving}
            label={saving ? 'Guardando…' : 'Aceptar y continuar'}
            onPress={() => void accept(notice.version)}
          />
          <Button disabled={saving} kind="secondary" label="No acepto" onPress={reject} />
          <DangerTextButton label="Borrar mi cuenta" onPress={onDeleteAccount} />
        </View>
      </ScrollView>
    </Screen>
  );
}

/** Whoever never accepted a version loses the account (ADR 0009). */
function consequence(acceptedBefore: boolean | null): string {
  if (acceptedBefore === null) {
    return '';
  }
  return acceptedBefore
    ? 'Tus datos no se borran, salvo que tú lo pidas.'
    : 'Como nunca has aceptado el aviso, borraremos tu cuenta a partir de las 24 horas de tu primer ingreso.';
}

const styles = StyleSheet.create({
  content: { flexGrow: 1, gap: spacing.extraLarge, justifyContent: 'space-between', padding: spacing.extraLarge },
  explanation: { gap: spacing.compact },
  icon: {
    alignItems: 'center',
    backgroundColor: colors.primarySoft,
    borderRadius: radius.card,
    height: iconBox.large,
    justifyContent: 'center',
    marginBottom: spacing.small,
    width: iconBox.large,
  },
  title: { ...typography.title, color: colors.text },
  lead: { ...typography.body, color: colors.textMuted },
  cardText: { ...typography.description, color: colors.textMuted, paddingTop: spacing.compact },
  link: { alignSelf: 'flex-start', justifyContent: 'center', minHeight: minTouchTarget },
  linkText: { ...typography.bodyStrong, color: colors.primary, textDecorationLine: 'underline' },
  actions: { gap: spacing.compact },
  note: { ...typography.small, color: colors.textMuted, textAlign: 'center' },
});
