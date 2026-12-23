import { router } from 'expo-router';
import { Pressable, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { COLLECTION_TYPE_LABEL } from '@/lib/portfolio/labels';
import { useCollections, usePortfolioCapabilities } from '@/lib/portfolio/queries';
import type { PortfolioCollection } from '@/lib/portfolio/types';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Button, Text } from '../ui';

import { StatusBadge } from './status-badge';

export function CollectionCard({ collection }: { collection: PortfolioCollection }) {
  const t = useTranslations();
  const { colors, spacing, radiusRoles } = useAppTheme();
  const title = collection.title?.trim() || t('mobile.portfolio.untitled');
  const type = t(COLLECTION_TYPE_LABEL[collection.collectionType]);
  const count = t('mobile.portfolio.collections.pieces', { count: collection.itemCount ?? 0 });
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={[title, type, count].join(', ')}
      onPress={() => router.push({ pathname: '/portfolio/collection/[collectionId]', params: { collectionId: collection.id, schoolId: collection.schoolId } })}
      style={({ pressed }) => ({ gap: spacing[1], padding: spacing[4], borderRadius: radiusRoles.card, borderWidth: 1, borderColor: colors.border, backgroundColor: pressed ? colors.muted : colors.card })}>
      <Text variant="heading" numberOfLines={2}>
        {title}
      </Text>
      <Text variant="caption">{`${type} · ${count}`}</Text>
      <StatusBadge status={collection.status} />
    </Pressable>
  );
}

/** A child's collections on the family page: only where the school has the full portfolio on; nothing at all otherwise. */
export function ChildCollections({ schoolId, studentId }: { schoolId: string; studentId: string }) {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const caps = usePortfolioCapabilities(schoolId);
  const { query, collections } = useCollections(schoolId, studentId, caps.data?.fullEnabled === true);
  if (collections.length === 0) return null;
  return (
    <View style={{ gap: spacing[3] }}>
      <Text variant="heading" accessibilityRole="header">
        {t('mobile.portfolio.collections.title')}
      </Text>
      {collections.map((collection) => (
        <CollectionCard key={collection.id} collection={collection} />
      ))}
      {query.hasNextPage ? <Button fullWidth={false} variant="ghost" label={t('mobile.portfolio.collections.more')} loading={query.isFetchingNextPage} onPress={() => void query.fetchNextPage()} /> : null}
    </View>
  );
}
