import { useEffect, useState } from 'react';
import { ScrollView, StyleSheet, Text, View } from 'react-native';

import { colors, radius, spacing, typography } from '../theme/tokens';
import { DemoBanner } from '../session/DemoBanner';
import { BackButton } from '../ui/BackButton';
import { Button } from '../ui/Button';
import { CONNECTION_MESSAGES } from '../ui/connectionMessages';
import { ConnectingView } from '../ui/ConnectingView';
import { Screen } from '../ui/Screen';
import { StatusView } from '../ui/StatusView';
import { useAnnouncement } from '../ui/useAnnouncement';
import { parseMarkdown, type Block } from './markdown';
import { usePrivacyNotice } from './PrivacyNoticeProvider';

export function PrivacyNoticeScreen({ onBack }: { onBack: () => void }) {
  const { notice, failure, load } = usePrivacyNotice();
  const [waited] = useState(!notice);
  useAnnouncement(waited && notice ? 'Aviso de privacidad cargado.' : null);

  useEffect(() => {
    if (!notice) {
      void load();
    }
    // Only when the screen opens. After an error, the person decides when to try again.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  return (
    <Screen>
      <DemoBanner />
      <BackButton onPress={onBack} />
      {notice ? (
        <Notice blocks={parseMarkdown(notice.content)} />
      ) : failure ? (
        <StatusView tone="danger" {...CONNECTION_MESSAGES[failure]}>
          <Button label="Reintentar" onPress={() => void load()} />
        </StatusView>
      ) : (
        <ConnectingView />
      )}
    </Screen>
  );
}

/** The title and the version go above the card. */
function Notice({ blocks }: { blocks: Block[] }) {
  const firstHeading = blocks.findIndex(({ kind }) => kind === 'heading');
  const start = firstHeading < 0 ? blocks.length : firstHeading;
  return (
    <ScrollView contentContainerStyle={styles.content}>
      {blocks.slice(0, start).map((block, index) => (
        <NoticeBlock block={block} key={index} />
      ))}
      {start < blocks.length && (
        <View style={styles.card}>
          {blocks.slice(start).map((block, index) => (
            <NoticeBlock block={block} first={index === 0} key={index} />
          ))}
        </View>
      )}
    </ScrollView>
  );
}

function NoticeBlock({ block, first = false }: { block: Block; first?: boolean }) {
  if ('text' in block) {
    return (
      <Text
        accessibilityRole="header"
        style={block.kind === 'title' ? styles.title : [styles.heading, !first && styles.nextHeading]}
      >
        {block.text}
      </Text>
    );
  }
  const text = block.spans.map((span, index) => (
    <Text key={index} style={span.bold && styles.bold}>
      {span.text}
    </Text>
  ));
  return block.kind === 'item' ? (
    <View style={styles.item}>
      <Text accessibilityElementsHidden importantForAccessibility="no" style={styles.text}>
        •
      </Text>
      <Text style={[styles.text, styles.itemText]}>{text}</Text>
    </View>
  ) : (
    <Text selectable style={styles.text}>
      {text}
    </Text>
  );
}

const styles = StyleSheet.create({
  content: { gap: spacing.small, padding: spacing.large },
  title: { ...typography.title, color: colors.text },
  card: {
    backgroundColor: colors.surface,
    borderColor: colors.border,
    borderRadius: radius.card,
    borderWidth: 1,
    gap: spacing.small,
    marginTop: spacing.small,
    padding: spacing.large,
  },
  heading: { ...typography.heading, color: colors.text },
  nextHeading: { marginTop: spacing.compact },
  text: { ...typography.description, color: colors.textMuted },
  bold: { color: colors.text, fontWeight: '600' },
  item: { flexDirection: 'row', gap: spacing.small },
  itemText: { flex: 1 },
});
