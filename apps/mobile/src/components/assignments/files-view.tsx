import { SymbolView } from 'expo-symbols';
import { View } from 'react-native';
import { useTranslations } from 'use-intl';

import type { AssignmentFile } from '@/lib/assignments/types';
import { useFullQuality } from '@/lib/data-saver/use-data-saver';
import { aspectOf, clampAspect } from '@/lib/feed/media-layout';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { FeedImage } from '../feed/feed-image';
import { LoadFullQuality } from '../media/load-full-quality';
import { Text } from '../ui';

/**
 * The files of an assignment or of a hand-in, one under the other at the width of the screen (MEDIUM variants, signed links never
 * stored). The API only lists files that are READY and readable by this person, so nothing is said about scanning here. A PDF has
 * no preview on the phone.
 */
export function FilesView({ files, title }: { files: readonly AssignmentFile[]; title: string }) {
  const t = useTranslations();
  const { colors, spacing, radiusRoles } = useAppTheme();
  const quality = useFullQuality();
  const sorted = [...files].sort((a, b) => (a.sortOrder ?? 0) - (b.sortOrder ?? 0));
  if (sorted.length === 0) return null;
  const hasImages = sorted.some((file) => file.kind === 'IMAGE');
  return (
    <View style={{ gap: spacing[3] }}>
      {hasImages && quality.offer ? <LoadFullQuality onPress={quality.load} /> : null}
      {sorted.map((file, index) =>
        file.kind === 'IMAGE' ? (
          <FeedImage
            key={file.mediaId}
            mediaId={file.mediaId}
            available={file.variants}
            variant="MEDIUM"
            fullQuality={quality.fullQuality}
            contentFit="contain"
            label={sorted.length > 1 ? `${title}, ${t('mobile.assignments.file.label', { n: index + 1, total: sorted.length })}` : title}
            style={{ width: '100%', aspectRatio: clampAspect(aspectOf(file)), borderRadius: radiusRoles.card }}
          />
        ) : (
          <View
            key={file.mediaId}
            accessible
            accessibilityLabel={t('mobile.assignments.file.document')}
            style={{ flexDirection: 'row', alignItems: 'center', gap: spacing[3], padding: spacing[4], borderRadius: radiusRoles.card, backgroundColor: colors.muted }}>
            <SymbolView name={{ ios: 'doc.richtext', android: 'description', web: 'description' }} size={32} tintColor={colors.mutedForeground} />
            <View style={{ flex: 1 }}>
              <Text variant="label">{t('mobile.assignments.file.document')}</Text>
              <Text variant="caption">{t('mobile.assignments.file.documentHint')}</Text>
            </View>
          </View>
        ),
      )}
    </View>
  );
}
