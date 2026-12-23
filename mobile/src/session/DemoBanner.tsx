import { StyleSheet, Text, View } from 'react-native';

import { colors, radius, spacing, typography } from '../theme/tokens';
import { useDemo } from './SessionProvider';

/** Always visible in the demo: it stays out of what scrolls. */
export function DemoBanner() {
  return useDemo() ? (
    <View accessible style={styles.banner}>
      <Text style={styles.title}>Modo demo</Text>
      <Text style={styles.detail}>Tu cuenta de prueba deja de funcionar a las 24 horas.</Text>
    </View>
  ) : null;
}

const styles = StyleSheet.create({
  banner: {
    backgroundColor: colors.primarySoft,
    borderRadius: radius.banner,
    marginHorizontal: spacing.large,
    marginTop: spacing.small,
    paddingHorizontal: spacing.medium,
    paddingVertical: spacing.compact,
  },
  title: { ...typography.bodyStrong, color: colors.primaryStrong },
  detail: { ...typography.small, color: colors.primaryStrong },
});
