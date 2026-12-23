import type { LucideIcon } from 'lucide-react-native';
import type { ReactNode } from 'react';
import { ActivityIndicator, ScrollView, StyleSheet, Text, View } from 'react-native';

import { colors, iconBox, radius, spacing, typography } from '../theme/tokens';
import { useAnnouncement } from './useAnnouncement';

interface Props {
  /** Without an icon, it shows progress. */
  icon?: LucideIcon;
  tone?: 'neutral' | 'danger';
  title: string;
  detail: string;
  /** Buttons at the bottom. */
  children?: ReactNode;
  /** An empty state is part of its screen, so it is not announced. */
  announced?: boolean;
}

/** The loading, empty and error states. */
export function StatusView({ icon: Icon, tone = 'neutral', title, detail, children, announced = true }: Props) {
  // VoiceOver only pauses between both with a sign.
  const spokenTitle = /[.…?!]$/.test(title) ? title : `${title}.`;
  useAnnouncement(announced ? `${spokenTitle} ${detail}` : null);
  const danger = tone === 'danger';

  return (
    <ScrollView contentContainerStyle={styles.content} style={styles.scroll}>
      <View style={styles.message}>
        {Icon ? (
          <View
            accessibilityElementsHidden
            importantForAccessibility="no-hide-descendants"
            style={[styles.icon, danger && styles.dangerIcon]}
          >
            <Icon color={danger ? colors.danger : colors.primary} size={26} strokeWidth={2} />
          </View>
        ) : (
          <ActivityIndicator accessibilityLabel="Cargando" color={colors.primary} size="large" />
        )}
        <Text accessibilityRole="header" style={[styles.title, danger && styles.dangerTitle]}>
          {title}
        </Text>
        <Text style={styles.detail}>{detail}</Text>
      </View>
      {children && <View style={styles.actions}>{children}</View>}
    </ScrollView>
  );
}

const styles = StyleSheet.create({
  scroll: { flex: 1 },
  content: { flexGrow: 1, padding: spacing.large },
  message: { alignItems: 'center', flexGrow: 1, gap: spacing.compact, justifyContent: 'center' },
  icon: {
    alignItems: 'center',
    backgroundColor: colors.primarySoft,
    borderRadius: radius.card,
    height: iconBox.large,
    justifyContent: 'center',
    width: iconBox.large,
  },
  dangerIcon: { backgroundColor: colors.neutralSoft },
  title: { ...typography.subtitle, color: colors.text, textAlign: 'center' },
  dangerTitle: { color: colors.danger },
  detail: { ...typography.body, color: colors.textMuted, textAlign: 'center' },
  actions: { gap: spacing.compact, paddingTop: spacing.large },
});
