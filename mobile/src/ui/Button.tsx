import type { ReactNode } from 'react';
import { Pressable, StyleSheet, Text } from 'react-native';

import { buttonHeight, colors, minTouchTarget, radius, spacing, typography } from '../theme/tokens';

interface Props {
  label: string;
  onPress: () => void;
  /** `danger` destroys something for good. `secondaryDanger` only closes or revokes. */
  kind?: 'primary' | 'secondary' | 'danger' | 'secondaryDanger';
  icon?: ReactNode;
  disabled?: boolean;
  /** Inside a card. */
  compact?: boolean;
}

export function Button({ label, onPress, kind = 'primary', icon, disabled = false, compact = false }: Props) {
  const { button, pressed: pressedStyle, text } = KINDS[kind];
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityState={{ disabled }}
      disabled={disabled}
      onPress={onPress}
      style={({ pressed }) => [
        styles.button,
        compact && styles.compact,
        button,
        pressed && pressedStyle,
        disabled && styles.disabled,
      ]}
    >
      {icon}
      <Text style={[styles.label, text]}>{label}</Text>
    </Pressable>
  );
}

const styles = StyleSheet.create({
  button: {
    alignItems: 'center',
    alignSelf: 'stretch',
    borderRadius: radius.button,
    borderWidth: 1,
    flexDirection: 'row',
    gap: spacing.compact,
    justifyContent: 'center',
    minHeight: buttonHeight,
    paddingHorizontal: spacing.large,
    paddingVertical: spacing.small,
  },
  compact: { borderRadius: radius.control, minHeight: minTouchTarget },
  disabled: { opacity: 0.5 },
  primary: { backgroundColor: colors.primary, borderColor: colors.primary },
  primaryPressed: { backgroundColor: colors.primaryStrong, borderColor: colors.primaryStrong },
  danger: { backgroundColor: colors.danger, borderColor: colors.danger },
  dangerPressed: { backgroundColor: colors.dangerStrong, borderColor: colors.dangerStrong },
  secondary: { backgroundColor: colors.surface, borderColor: colors.buttonBorder },
  secondaryPressed: { backgroundColor: colors.neutralSoft },
  label: { ...typography.button, flexShrink: 1, textAlign: 'center' },
  text: { color: colors.text },
  onPrimary: { color: colors.onPrimary },
  dangerText: { color: colors.danger },
});

const KINDS = {
  primary: { button: styles.primary, pressed: styles.primaryPressed, text: styles.onPrimary },
  danger: { button: styles.danger, pressed: styles.dangerPressed, text: styles.onPrimary },
  secondary: { button: styles.secondary, pressed: styles.secondaryPressed, text: styles.text },
  secondaryDanger: { button: styles.secondary, pressed: styles.secondaryPressed, text: styles.dangerText },
};
