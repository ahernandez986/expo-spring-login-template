import CircleAlert from 'lucide-react-native/icons/circle-alert';
import { StyleSheet, Text, View } from 'react-native';

import { colors, radius, spacing, typography } from '../theme/tokens';
import { useAnnouncement } from './useAnnouncement';

export interface Message {
  text: string;
  failed?: boolean;
}

/** What happened with the last action, when it does not need a whole screen. */
export function Banner({ message }: { message: Message | null }) {
  useAnnouncement(message && message.text);
  return message ? (
    <View accessible style={[styles.banner, message.failed && styles.failed]}>
      {message.failed && <CircleAlert color={colors.danger} size={18} strokeWidth={2} />}
      <Text style={[styles.text, message.failed && styles.failedText]}>{message.text}</Text>
    </View>
  ) : null;
}

const styles = StyleSheet.create({
  banner: {
    alignItems: 'center',
    backgroundColor: colors.primarySoft,
    borderRadius: radius.banner,
    flexDirection: 'row',
    gap: spacing.small,
    padding: spacing.medium,
  },
  failed: { backgroundColor: colors.neutralSoft },
  text: { ...typography.description, color: colors.primaryStrong, flex: 1 },
  failedText: { color: colors.danger },
});
