import { useLocalSearchParams } from 'expo-router';
import { RefreshControl } from 'react-native';
import { useTranslations } from 'use-intl';

import { ResourceCard } from '@/components/library/resource-card';
import { LibraryState } from '@/components/library/state';
import { Screen, Text } from '@/components/ui';
import { useLibraryCollection } from '@/lib/library/queries';
import { useAppTheme } from '@/lib/theme/theme-provider';

/** One collection with the resources the API lets this reader see. */
export default function CollectionScreen() {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const { collectionId, schoolId } = useLocalSearchParams<{ collectionId: string; schoolId: string }>();
  const query = useLibraryCollection(schoolId, collectionId);
  const data = query.data;
  return (
    <Screen scroll edges={['bottom']} contentStyle={{ gap: spacing[3] }} refreshControl={<RefreshControl refreshing={query.isRefetching} onRefresh={() => void query.refetch()} tintColor={colors.primary} />}>
      {!data ? (
        <LibraryState error={query.error} paused={query.fetchStatus === 'paused'} onRetry={() => void query.refetch()} />
      ) : (
        <>
          <Text variant="title">{data.collection.title}</Text>
          {data.collection.description ? <Text>{data.collection.description}</Text> : null}
          {data.resources.length === 0 ? <Text variant="caption">{t('mobile.library.collectionEmpty')}</Text> : null}
          {data.resources.map((resource) => (
            <ResourceCard key={resource.id} resource={resource} />
          ))}
        </>
      )}
    </Screen>
  );
}
