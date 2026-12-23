import { router, useLocalSearchParams } from 'expo-router';
import { ActivityIndicator, RefreshControl } from 'react-native';
import { useTranslations } from 'use-intl';

import { CollectionCard } from '@/components/portfolio/collection-card';
import { NeedsConnection } from '@/components/portfolio/needs-connection';
import { ProblemBanner } from '@/components/problem-banner';
import { Button, EmptyState, Screen } from '@/components/ui';
import { studentRefs } from '@/lib/assignments/model';
import { useMe } from '@/lib/auth/use-me';
import { listState } from '@/lib/portfolio/model';
import { useCollections, usePortfolioCapabilities } from '@/lib/portfolio/queries';
import { useAppTheme } from '@/lib/theme/theme-provider';

/** The signed-in student's collections in one school, in every status. "New collection" only when the API says they may curate. */
export default function MyCollections() {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const { schoolId } = useLocalSearchParams<{ schoolId: string }>();
  const me = useMe();
  const studentId = studentRefs(me.data?.memberships).find((ref) => ref.schoolId === schoolId)?.studentId;
  const caps = usePortfolioCapabilities(schoolId);
  const { query, collections } = useCollections(schoolId, studentId, caps.data?.fullEnabled === true);
  const state = listState({ isPending: query.isPending, isError: query.isError, error: query.error, fetchStatus: query.fetchStatus, hasItems: collections.length > 0 });

  return (
    <Screen scroll edges={['bottom']} refreshControl={<RefreshControl refreshing={query.isRefetching} onRefresh={() => void query.refetch()} tintColor={colors.primary} />} contentStyle={{ gap: spacing[3] }}>
      {caps.data?.studentMayCurate ? <Button label={t('mobile.portfolio.collections.add')} onPress={() => router.push({ pathname: '/portfolio/collection-form', params: { schoolId } })} /> : null}
      {state === 'loading' ? (
        <ActivityIndicator color={colors.primary} />
      ) : state === 'offline' ? (
        <NeedsConnection onRetry={() => void query.refetch()} />
      ) : state === 'error' ? (
        <ProblemBanner error={query.error} fallbackTitle={t('mobile.portfolio.loadFailedTitle')} fallbackBody={t('mobile.portfolio.loadFailedBody')} onRetry={() => void query.refetch()} />
      ) : state === 'empty' ? (
        <EmptyState icon={{ ios: 'square.stack', android: 'collections_bookmark' }} title={t('mobile.portfolio.collections.emptyTitle')} body={t('mobile.portfolio.collections.emptyBody')} />
      ) : null}
      {collections.map((collection) => (
        <CollectionCard key={collection.id} collection={collection} />
      ))}
      {query.hasNextPage ? <Button fullWidth={false} variant="ghost" label={t('mobile.portfolio.collections.more')} loading={query.isFetchingNextPage} onPress={() => void query.fetchNextPage()} /> : null}
    </Screen>
  );
}
