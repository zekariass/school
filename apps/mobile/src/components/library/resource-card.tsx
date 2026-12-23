import { router } from 'expo-router';
import { SymbolView } from 'expo-symbols';
import { Pressable, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { STATUS_LABEL, typeLabel } from '@/lib/library/labels';
import { safeLink } from '@/lib/library/model';
import type { LibraryResource } from '@/lib/library/types';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { FeedImage } from '../feed/feed-image';
import { Text } from '../ui';

/** One resource in a list: a THUMB for a picture, an icon for anything else, only the host of a link. */
export function ResourceCard({ resource }: { resource: LibraryResource }) {
  const t = useTranslations();
  const { colors, radii, spacing, radiusRoles } = useAppTheme();
  const type = t(typeLabel(resource.resourceType));
  const picture = resource.media?.kind === 'IMAGE' ? resource.media : null;
  const detail = [type, resource.authorName, safeLink(resource.externalUrl)?.host].filter(Boolean).join(' · ');
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={`${resource.title}, ${detail}`}
      onPress={() => router.push({ pathname: '/library/resource/[resourceId]', params: { resourceId: resource.id, schoolId: resource.schoolId } })}
      style={({ pressed }) => ({ flexDirection: 'row', gap: spacing[3], padding: spacing[3], borderRadius: radiusRoles.card, borderWidth: 1, borderColor: colors.border, backgroundColor: pressed ? colors.muted : colors.card })}>
      <View style={{ width: 64, height: 64, borderRadius: radii.lg, overflow: 'hidden', alignItems: 'center', justifyContent: 'center', backgroundColor: colors.muted }}>
        {picture ? (
          <FeedImage mediaId={picture.id} available={picture.variants} variant="THUMB" label={resource.title} style={{ width: 64, height: 64 }} />
        ) : (
          <SymbolView name={{ ios: 'book', android: 'menu_book', web: 'menu_book' }} size={28} tintColor={colors.mutedForeground} />
        )}
      </View>
      <View style={{ flex: 1, gap: 4 }}>
        <Text variant="heading" numberOfLines={2}>
          {resource.title}
        </Text>
        <Text variant="caption" numberOfLines={2}>
          {detail}
        </Text>
        {resource.status !== 'PUBLISHED' ? <Text variant="caption">{t(STATUS_LABEL[resource.status])}</Text> : null}
      </View>
    </Pressable>
  );
}
