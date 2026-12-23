import { useFonts } from 'expo-font';
import { Stack } from 'expo-router';
import { StatusBar } from 'expo-status-bar';
import CircleAlert from 'lucide-react-native/icons/circle-alert';
import { useState } from 'react';
import { StyleSheet, View } from 'react-native';
import { SafeAreaProvider } from 'react-native-safe-area-context';

import { getBaseUrl } from '../api/baseUrl';
import { PrivacyNoticeProvider } from '../privacy/PrivacyNoticeProvider';
import { useNoticeCheck } from '../privacy/useNoticeCheck';
import { Session } from '../session/session';
import { SessionProvider, useSessionState } from '../session/SessionProvider';
import { fonts } from '../theme/fonts';
import { colors } from '../theme/tokens';
import { Screen } from '../ui/Screen';
import { StatusView } from '../ui/StatusView';

export default function RootLayout() {
  const [loaded, error] = useFonts(fonts);
  const [baseUrl] = useState(getBaseUrl);
  const [session] = useState(() => (baseUrl ? new Session(baseUrl) : null));

  return (
    <SafeAreaProvider>
      <StatusBar style="dark" />
      {!loaded && !error ? (
        // Waits for the fonts to avoid a visible change of letter, but never blocks the app if they fail.
        <View style={styles.waiting} />
      ) : baseUrl && session ? (
        <SessionProvider session={session}>
          <PrivacyNoticeProvider baseUrl={baseUrl}>
            <Navigation />
          </PrivacyNoticeProvider>
        </SessionProvider>
      ) : (
        <Screen>
          <StatusView
            detail="Esta versión de la app no tiene una dirección válida del servidor. Instala una versión actualizada o avisa al responsable de la app."
            icon={CircleAlert}
            title="Falta configurar el servidor"
            tone="danger"
          />
        </Screen>
      )}
    </SafeAreaProvider>
  );
}

/** The guards only order the screens. The server checks every permission (ADR 0010). */
function Navigation() {
  const state = useSessionState();
  useNoticeCheck();
  if (state.status === 'loading') {
    return <View style={styles.waiting} />;
  }
  const signedIn = state.status === 'signedIn';
  const noticeOutdated = signedIn && state.noticeOutdated;
  const demo = signedIn && state.demo;
  return (
    <Stack screenOptions={{ headerShown: false, contentStyle: styles.waiting }}>
      <Stack.Protected guard={signedIn} redirectTo="welcome">
        <Stack.Protected guard={!noticeOutdated} redirectTo="notice-update">
          <Stack.Screen name="(tabs)" />
          <Stack.Screen name="security" />
        </Stack.Protected>
        <Stack.Protected guard={noticeOutdated} redirectTo="(tabs)">
          <Stack.Screen name="notice-update" />
        </Stack.Protected>
        {/* Also for whoever does not accept the notice. */}
        <Stack.Protected guard={!demo} redirectTo="(tabs)">
          {/* Without the gesture: nobody should leave without knowing how the deletion ended. */}
          <Stack.Screen name="delete-account" options={{ gestureEnabled: false }} />
        </Stack.Protected>
      </Stack.Protected>
      <Stack.Protected guard={!signedIn} redirectTo="(tabs)">
        <Stack.Screen name="welcome" />
      </Stack.Protected>
      <Stack.Screen name="privacy-notice" />
    </Stack>
  );
}

const styles = StyleSheet.create({ waiting: { flex: 1, backgroundColor: colors.background } });
