import Inbox from 'lucide-react-native/icons/inbox';
import { StyleSheet, Text } from 'react-native';

import { DemoBanner } from '../session/DemoBanner';
import { colors, spacing, typography } from '../theme/tokens';
import { Screen } from '../ui/Screen';
import { StatusView } from '../ui/StatusView';

/** Replace it with the first screen of your app, and update `HOME` in `testing/app.ts`. */
export function HomeScreen() {
  return (
    <Screen edges={['top', 'left', 'right']}>
      <DemoBanner />
      <Text accessibilityRole="header" style={styles.title}>
        Inicio
      </Text>
      <StatusView
        announced={false}
        detail="Esta pantalla es el punto de partida de tu app."
        icon={Inbox}
        title="Aún no hay nada aquí"
      />
    </Screen>
  );
}

const styles = StyleSheet.create({
  title: { ...typography.title, color: colors.text, padding: spacing.large, paddingBottom: 0 },
});
