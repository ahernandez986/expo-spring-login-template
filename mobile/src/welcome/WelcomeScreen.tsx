import { useEffect } from 'react';
import { Pressable, ScrollView, StyleSheet, Text, View } from 'react-native';

import { identity } from '../identity';
import { usePrivacyNotice } from '../privacy/PrivacyNoticeProvider';
import type { Session } from '../session/session';
import { useSessionState } from '../session/SessionProvider';
import { colors, iconBox, minTouchTarget, radius, spacing, typography } from '../theme/tokens';
import { Button } from '../ui/Button';
import { ConnectingView } from '../ui/ConnectingView';
import { Screen } from '../ui/Screen';
import { StatusView } from '../ui/StatusView';
import { useAnnouncement } from '../ui/useAnnouncement';
import { describeFailure } from './failures';
import { GoogleButton } from './GoogleButton';
import { useSignIn } from './useSignIn';

const { name, logo: Logo, summary, features } = identity;

const SIGNED_OUT_MESSAGES = {
  ended: 'Tu sesión terminó. Para continuar, entra de nuevo.',
  deleted: 'Tu cuenta se borró. Si entras de nuevo con Google, empezarás con una cuenta vacía.',
  maybeDeleted:
    'Tu sesión terminó y es probable que tu cuenta ya se haya borrado. Si entras de nuevo con Google y ya no existía, empezarás con una cuenta vacía.',
};

const DEMO = 'Probar demo sin cuenta';

interface Props {
  baseUrl: string;
  session: Session;
  onOpenNotice: () => void;
}

export function WelcomeScreen({ baseUrl, session, onOpenNotice }: Props) {
  const { notice, load } = usePrivacyNotice();
  const { state, signIn, reset } = useSignIn(baseUrl, session);

  // Starts to wake up the server while the person reads.
  useEffect(() => void load(), [load]);

  if (state.step === 'connecting') {
    return (
      <Screen>
        <ConnectingView>
          <Button kind="secondary" label="Cancelar" onPress={reset} />
        </ConnectingView>
      </Screen>
    );
  }
  if (state.step === 'browser') {
    return (
      <Screen>
        <StatusView detail="Termina de entrar en la ventana del navegador." title="Esperando a Google…" />
      </Screen>
    );
  }
  if (state.step === 'finishing') {
    return (
      <Screen>
        <StatusView
          detail="Esto suele tardar unos segundos."
          title={state.method === 'demo' ? 'Preparando el demo…' : 'Iniciando tu sesión…'}
        />
      </Screen>
    );
  }
  if (state.step === 'failed' && state.failure.reason !== 'cancelled') {
    const { retry, ...message } = describeFailure(state.failure);
    const demoHelps = state.method === 'google' && !retry;
    return (
      <Screen>
        <StatusView tone="danger" {...message}>
          {retry && <Button label="Reintentar" onPress={() => void signIn(state.method)} />}
          {demoHelps && <Button label={DEMO} onPress={() => void signIn('demo')} />}
          <Button kind={retry || demoHelps ? 'secondary' : 'primary'} label="Volver al inicio" onPress={reset} />
        </StatusView>
      </Screen>
    );
  }
  return (
    <Welcome
      message={
        state.step === 'failed'
          ? 'No terminaste de entrar con Google. Puedes intentarlo cuando quieras.'
          : state.step === 'noticeChanged'
            ? 'El aviso de privacidad cambió. Puedes leerlo antes de continuar con Google.'
            : null
      }
      onDemo={() => void signIn('demo')}
      onGoogle={() => void signIn('google')}
      onOpenNotice={() => {
        if (!notice) {
          // Before the screen opens, so it does not start with the error of an earlier attempt.
          void load();
        }
        onOpenNotice();
      }}
    />
  );
}

interface WelcomeProps {
  /** About the last attempt. */
  message: string | null;
  onGoogle: () => void;
  onDemo: () => void;
  onOpenNotice: () => void;
}

function Welcome({ message: attempt, onGoogle, onDemo, onOpenNotice }: WelcomeProps) {
  const state = useSessionState();
  const reason = state.status === 'signedOut' ? state.reason : null;
  const message = attempt ?? (reason && SIGNED_OUT_MESSAGES[reason]);
  useAnnouncement(message);

  return (
    <Screen>
      <ScrollView contentContainerStyle={styles.content}>
        {message && (
          <View style={styles.banner}>
            <Text style={styles.bannerText}>{message}</Text>
          </View>
        )}
        <View style={styles.presentation}>
          <View style={styles.logo}>
            <Logo color={colors.onPrimary} size={28} strokeWidth={2} />
          </View>
          <Text accessibilityRole="header" style={styles.name}>
            {name}
          </Text>
          <Text style={styles.lead}>{summary}</Text>
          {features.length > 0 && (
            <View style={styles.features}>
              {features.map(({ icon: Icon, title, detail }) => (
                <View accessible key={title} style={styles.feature}>
                  <View style={styles.featureIcon}>
                    <Icon color={colors.primary} size={18} strokeWidth={2} />
                  </View>
                  <View style={styles.featureText}>
                    <Text style={styles.featureTitle}>{title}</Text>
                    <Text style={styles.featureDetail}>{detail}</Text>
                  </View>
                </View>
              ))}
            </View>
          )}
        </View>
        <View>
          <View style={styles.consent}>
            <Text style={styles.note}>Al continuar con Google aceptas el</Text>
            {/* Apart from the sentence, because VoiceOver cannot open a link inside a text. */}
            <Pressable accessibilityRole="link" onPress={onOpenNotice} style={styles.link}>
              <Text style={styles.linkText}>Aviso de privacidad</Text>
            </Pressable>
          </View>
          <View style={styles.buttons}>
            <GoogleButton onPress={onGoogle} />
            <Button kind="secondary" label={DEMO} onPress={onDemo} />
          </View>
          <Text style={[styles.note, styles.demoNote]}>
            El demo guarda el modelo de tu dispositivo y las fechas de uso. Se borra después de 24 horas.
          </Text>
        </View>
      </ScrollView>
    </Screen>
  );
}

const styles = StyleSheet.create({
  content: { flexGrow: 1, gap: spacing.extraLarge, justifyContent: 'space-between', padding: spacing.extraLarge },
  banner: { backgroundColor: colors.primarySoft, borderRadius: radius.banner, padding: spacing.medium },
  bannerText: { ...typography.description, color: colors.primaryStrong },
  presentation: { gap: spacing.compact },
  logo: {
    alignItems: 'center',
    backgroundColor: colors.primary,
    borderRadius: radius.card,
    height: iconBox.large,
    justifyContent: 'center',
    marginBottom: spacing.medium,
    width: iconBox.large,
  },
  name: { ...typography.hero, color: colors.text },
  lead: { ...typography.lead, color: colors.textMuted },
  features: { gap: spacing.large, marginTop: spacing.large },
  feature: { flexDirection: 'row', gap: spacing.medium },
  featureIcon: {
    alignItems: 'center',
    backgroundColor: colors.primarySoft,
    borderRadius: radius.control,
    height: iconBox.medium,
    justifyContent: 'center',
    width: iconBox.medium,
  },
  featureText: { flex: 1 },
  featureTitle: { ...typography.bodyStrong, color: colors.text },
  featureDetail: { ...typography.description, color: colors.textMuted },
  note: { ...typography.small, color: colors.textMuted, textAlign: 'center' },
  consent: { alignItems: 'center', columnGap: spacing.tiny, flexDirection: 'row', flexWrap: 'wrap', justifyContent: 'center' },
  link: { justifyContent: 'center', minHeight: minTouchTarget },
  linkText: { ...typography.small, color: colors.primary, textDecorationLine: 'underline' },
  buttons: { gap: spacing.compact },
  demoNote: { marginTop: spacing.compact },
});
