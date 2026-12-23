import { Pressable, StyleSheet, Text } from 'react-native';

import { colors, minTouchTarget, typography } from '../theme/tokens';

/** A destructive action that opens a screen to explain it. */
export function DangerTextButton({ label, onPress }: { label: string; onPress: () => void }) {
  return (
    <Pressable
      accessibilityRole="button"
      onPress={onPress}
      style={({ pressed }) => [styles.button, pressed && styles.pressed]}
    >
      <Text style={styles.label}>{label}</Text>
    </Pressable>
  );
}

const styles = StyleSheet.create({
  button: { alignItems: 'center', alignSelf: 'stretch', justifyContent: 'center', minHeight: minTouchTarget },
  pressed: { opacity: 0.6 },
  label: { ...typography.bodyStrong, color: colors.danger, textAlign: 'center' },
});
