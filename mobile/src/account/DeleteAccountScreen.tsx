import type { LucideIcon } from 'lucide-react-native';
import CircleAlert from 'lucide-react-native/icons/circle-alert';
import Shield from 'lucide-react-native/icons/shield';
import Smartphone from 'lucide-react-native/icons/smartphone';
import Trash2 from 'lucide-react-native/icons/trash-2';
import { ScrollView, StyleSheet, Text, View } from 'react-native';

import type { Session } from '../session/session';
import { colors, iconBox, radius, spacing, typography } from '../theme/tokens';
import { BackButton } from '../ui/BackButton';
import { Banner, type Message } from '../ui/Banner';
import { Button } from '../ui/Button';
import { Card, cardDivider } from '../ui/Card';
import { ConnectingView } from '../ui/ConnectingView';
import { Screen } from '../ui/Screen';
import { StatusView } from '../ui/StatusView';
import { useAnnouncement } from '../ui/useAnnouncement';
import { describeFailure } from './failures';
import { useDeleteAccount } from './useDeleteAccount';

/** Add here what your app stores, and also in the privacy notice. */
const DELETED: { icon: LucideIcon; text: string }[] = [
  { icon: Smartphone, text: 'Todas tus sesiones, en todos tus dispositivos' },
  { icon: Shield, text: 'Tu perfil y tu actividad de seguridad' },
];

const MESSAGES = {
  cancelled: 'No confirmaste tu identidad. Tu cuenta sigue igual.',
  expired: 'La confirmación venció y tu cuenta sigue igual. Confirma tu identidad de nuevo.',
};

const NOT_DELETED = {
  offline: {
    title: 'No sabemos si tu cuenta se borró',
    detail: 'El servidor no respondió. Revisa tu conexión y reintenta para comprobarlo.',
  },
  unavailable: {
    title: 'No pudimos confirmar el borrado',
    detail: 'El servidor no puede atenderte ahora. Reintenta en unos minutos.',
  },
};

interface Props {
  baseUrl: string;
  session: Session;
  onBack: () => void;
}

export function DeleteAccountScreen({ baseUrl, session, onBack }: Props) {
  const { state, confirmIdentity, remove, reset } = useDeleteAccount(baseUrl, session);

  switch (state.step) {
    case 'explain':
      return (
        <Explanation
          message={state.message && { text: MESSAGES[state.message] }}
          onBack={onBack}
          onConfirm={() => void confirmIdentity()}
        />
      );
    case 'connecting':
      return (
        <Screen>
          <BackButton onPress={onBack} />
          <ConnectingView />
        </Screen>
      );
    case 'browser':
      return (
        <Screen>
          <StatusView detail="Termina de entrar en la ventana del navegador." title="Esperando a Google…" />
        </Screen>
      );
    case 'finishing':
      return (
        <Screen>
          <StatusView detail="Esto suele tardar unos segundos." title="Confirmando tu identidad…" />
        </Screen>
      );
    case 'failed': {
      const { retry, ...message } = describeFailure(state.failure);
      return (
        <Screen>
          <StatusView tone="danger" {...message}>
            {retry && <Button label="Reintentar" onPress={() => void confirmIdentity()} />}
            <Button kind={retry ? 'secondary' : 'primary'} label="Regresar" onPress={reset} />
          </StatusView>
        </Screen>
      );
    }
    case 'confirm':
      return <Confirmation onBack={reset} onDelete={() => void remove(state)} onKeep={onBack} />;
    case 'deleting':
      return (
        <Screen>
          <StatusView detail="No cierres la app." title="Borrando tu cuenta…" />
        </Screen>
      );
    case 'notDeleted':
      return (
        <Screen>
          <StatusView icon={CircleAlert} tone="danger" {...NOT_DELETED[state.reason]}>
            <Button label="Reintentar" onPress={() => void remove(state)} />
            <Button kind="secondary" label="Regresar" onPress={onBack} />
          </StatusView>
        </Screen>
      );
  }
}

interface ExplanationProps {
  message: Message | null;
  onBack: () => void;
  onConfirm: () => void;
}

function Explanation({ message, onBack, onConfirm }: ExplanationProps) {
  return (
    <Screen>
      <BackButton onPress={onBack} />
      <ScrollView contentContainerStyle={styles.content}>
        <View style={styles.explanation}>
          <Banner message={message} />
          <View style={styles.heading}>
            <Text accessibilityRole="header" style={styles.title}>
              Borrar tu cuenta
            </Text>
            <Text style={styles.lead}>Se borrará de forma definitiva todo lo que guardamos de ti.</Text>
          </View>
          <Card>
            {DELETED.map(({ icon: Icon, text }, index) => (
              <View accessible key={text} style={[styles.row, index > 0 && cardDivider]}>
                <Icon color={colors.textMuted} size={20} strokeWidth={2} />
                <Text style={styles.rowText}>{text}</Text>
              </View>
            ))}
          </Card>
          <View accessible style={styles.warning}>
            <CircleAlert color={colors.danger} size={20} strokeWidth={2} />
            <Text style={styles.warningText}>No podrás recuperar tus datos.</Text>
          </View>
          <Text style={styles.note}>
            Los respaldos de nuestros proveedores pueden tardar hasta 30 días en borrarse. Guardaremos 90 días un
            registro de que se borró una cuenta, sin datos que te identifiquen.
          </Text>
        </View>
        <View style={styles.actions}>
          <Text style={[styles.note, styles.centered]}>
            Primero confirma que eres tú. Google te pedirá entrar de nuevo.
          </Text>
          <Button label="Confirmar mi identidad" onPress={onConfirm} />
          <Button kind="secondary" label="Cancelar" onPress={onBack} />
        </View>
      </ScrollView>
    </Screen>
  );
}

interface ConfirmationProps {
  onBack: () => void;
  onDelete: () => void;
  onKeep: () => void;
}

function Confirmation({ onBack, onDelete, onKeep }: ConfirmationProps) {
  useAnnouncement('Identidad confirmada. ¿Borrar tu cuenta para siempre?');
  return (
    <Screen>
      <BackButton onPress={onBack} />
      <ScrollView contentContainerStyle={styles.content}>
        <View style={styles.question}>
          <View style={styles.icon}>
            <Trash2 color={colors.danger} size={26} strokeWidth={2} />
          </View>
          <Text accessibilityRole="header" style={styles.questionTitle}>
            ¿Borrar tu cuenta para siempre?
          </Text>
          <Text style={[styles.lead, styles.centered]}>
            Se borrarán todos tus datos y se cerrarán todas tus sesiones. Esto no se puede deshacer.
          </Text>
          <View style={styles.badge}>
            <Text style={styles.badgeText}>Identidad confirmada</Text>
          </View>
        </View>
        <View style={styles.actions}>
          <Button
            icon={<Trash2 color={colors.onPrimary} size={18} strokeWidth={2} />}
            kind="danger"
            label="Borrar definitivamente"
            onPress={onDelete}
          />
          <Button kind="secondary" label="Conservar mi cuenta" onPress={onKeep} />
        </View>
      </ScrollView>
    </Screen>
  );
}

const styles = StyleSheet.create({
  content: { flexGrow: 1, gap: spacing.extraLarge, justifyContent: 'space-between', padding: spacing.large },
  explanation: { gap: spacing.medium },
  heading: { gap: spacing.small },
  title: { ...typography.title, color: colors.text },
  lead: { ...typography.body, color: colors.textMuted },
  row: { alignItems: 'center', flexDirection: 'row', gap: spacing.compact, paddingVertical: spacing.compact },
  rowText: { ...typography.body, color: colors.text, flex: 1 },
  warning: { alignItems: 'center', flexDirection: 'row', gap: spacing.small },
  warningText: { ...typography.bodyStrong, color: colors.danger, flex: 1 },
  note: { ...typography.small, color: colors.textMuted },
  centered: { textAlign: 'center' },
  actions: { gap: spacing.compact },
  question: { alignItems: 'center', flexGrow: 1, gap: spacing.compact, justifyContent: 'center' },
  questionTitle: { ...typography.subtitle, color: colors.text, textAlign: 'center' },
  icon: {
    alignItems: 'center',
    backgroundColor: colors.neutralSoft,
    borderRadius: radius.card,
    height: iconBox.large,
    justifyContent: 'center',
    width: iconBox.large,
  },
  badge: {
    backgroundColor: colors.primarySoft,
    borderRadius: radius.badge,
    paddingHorizontal: spacing.compact,
    paddingVertical: spacing.tiny,
  },
  badgeText: { ...typography.small, color: colors.primaryStrong, fontWeight: '600' },
});
