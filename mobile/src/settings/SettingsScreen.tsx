import type { LucideIcon } from 'lucide-react-native';
import ChevronRight from 'lucide-react-native/icons/chevron-right';
import FileText from 'lucide-react-native/icons/file-text';
import LogOut from 'lucide-react-native/icons/log-out';
import Shield from 'lucide-react-native/icons/shield';
import { Alert, Pressable, ScrollView, StyleSheet, Text, View } from 'react-native';

import type { Me } from '../api/generated';
import { identity } from '../identity';
import { DemoBanner } from '../session/DemoBanner';
import { useDemo, useSession, useSessionState } from '../session/SessionProvider';
import { colors, iconBox, radius, spacing, typography } from '../theme/tokens';
import { Button } from '../ui/Button';
import { Card, cardDivider } from '../ui/Card';
import { dateAndTime, fullDate } from '../ui/dates';
import { Screen } from '../ui/Screen';
import { appVersion } from './appVersion';

interface Props {
  onOpenSecurity: () => void;
  onOpenNotice: () => void;
}

export function SettingsScreen({ onOpenSecurity, onOpenNotice }: Props) {
  const session = useSession();
  const state = useSessionState();
  const demo = useDemo();
  const profile = state.status === 'signedIn' ? state.profile : null;
  const failed = state.status === 'signedIn' && state.profileFailed;

  const confirm = () =>
    Alert.alert(
      '¿Cerrar sesión?',
      demo ? 'No podrás volver a abrir este demo.' : 'Para continuar, tendrás que entrar de nuevo con Google.',
      [
        { text: 'Cancelar', style: 'cancel' },
        { text: 'Cerrar sesión', style: 'destructive', onPress: () => void session?.signOut() },
      ],
    );

  return (
    <Screen edges={['top', 'left', 'right']}>
      <DemoBanner />
      <ScrollView contentContainerStyle={styles.content}>
        <Text accessibilityRole="header" style={styles.title}>
          Ajustes
        </Text>
        <Card>
          <Profile demo={demo} failed={failed} profile={profile} />
          {!profile && failed && (
            <View style={styles.retry}>
              <Button compact kind="secondary" label="Reintentar" onPress={() => void session?.check()} />
            </View>
          )}
        </Card>
        <Card>
          <Row
            detail={demo ? 'Sesiones y actividad' : 'Sesiones, actividad y borrar tu cuenta'}
            icon={Shield}
            onPress={onOpenSecurity}
            title="Seguridad"
          />
          <View style={cardDivider}>
            <Row detail={noticeDetail(profile)} icon={FileText} onPress={onOpenNotice} title="Aviso de privacidad" />
          </View>
        </Card>
        <Button
          icon={<LogOut color={colors.text} size={18} strokeWidth={2} />}
          kind="secondary"
          label="Cerrar sesión"
          onPress={confirm}
        />
        <Text style={styles.version}>{identity.name} · versión {appVersion()}</Text>
      </ScrollView>
    </Screen>
  );
}

function noticeDetail(profile: Me | null): string {
  const accepted = profile?.privacyNotice;
  return accepted
    ? `Versión ${accepted.version} · aceptado el ${fullDate(accepted.acceptedAt)}`
    : 'Qué datos guardamos y para qué';
}

function Profile({ demo, failed, profile }: { demo: boolean; failed: boolean; profile: Me | null }) {
  const name = demo ? 'Modo demo' : (profile?.name ?? 'Tu cuenta');
  const detail = profile
    ? demo
      ? profile.demoEndsAt && `Termina el ${dateAndTime(profile.demoEndsAt)}`
      : profile.email
    : failed
      ? 'No pudimos cargar tus datos.'
      : 'Cargando tus datos…';
  return (
    <View accessible style={styles.profile}>
      <View style={styles.avatar}>
        <Text accessibilityElementsHidden allowFontScaling={false} style={styles.initial}>
          {[...name][0]?.toUpperCase()}
        </Text>
      </View>
      <View style={styles.texts}>
        <Text style={styles.name}>{name}</Text>
        {detail && <Text style={styles.detail}>{detail}</Text>}
      </View>
    </View>
  );
}

interface RowProps {
  icon: LucideIcon;
  title: string;
  detail: string;
  onPress: () => void;
}

function Row({ icon: Icon, title, detail, onPress }: RowProps) {
  return (
    <Pressable
      accessibilityLabel={`${title}. ${detail}`}
      accessibilityRole="button"
      onPress={onPress}
      style={({ pressed }) => [styles.row, pressed && styles.rowPressed]}
    >
      <View style={styles.rowIcon}>
        <Icon color={colors.primary} size={18} strokeWidth={2} />
      </View>
      <View style={styles.texts}>
        <Text style={styles.rowTitle}>{title}</Text>
        <Text style={styles.detail}>{detail}</Text>
      </View>
      <ChevronRight color={colors.textMuted} size={18} strokeWidth={2} />
    </Pressable>
  );
}

const styles = StyleSheet.create({
  content: { gap: spacing.medium, padding: spacing.large },
  title: { ...typography.title, color: colors.text },
  profile: { alignItems: 'center', flexDirection: 'row', gap: spacing.compact, paddingVertical: spacing.compact },
  avatar: {
    alignItems: 'center',
    backgroundColor: colors.primarySoft,
    borderRadius: iconBox.back / 2,
    height: iconBox.back,
    justifyContent: 'center',
    width: iconBox.back,
  },
  initial: { ...typography.button, color: colors.primary },
  texts: { flex: 1 },
  name: { ...typography.bodyStrong, color: colors.text },
  detail: { ...typography.small, color: colors.textMuted },
  retry: { paddingBottom: spacing.compact },
  row: { alignItems: 'center', flexDirection: 'row', gap: spacing.compact, paddingVertical: spacing.compact },
  rowPressed: { opacity: 0.6 },
  rowIcon: {
    alignItems: 'center',
    backgroundColor: colors.primarySoft,
    borderRadius: radius.control,
    height: iconBox.medium,
    justifyContent: 'center',
    width: iconBox.medium,
  },
  rowTitle: { ...typography.bodyStrong, color: colors.text },
  version: { ...typography.small, color: colors.textMuted, textAlign: 'center' },
});
