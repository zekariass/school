import { useQueryClient } from '@tanstack/react-query';
import { router, useLocalSearchParams } from 'expo-router';
import { useState } from 'react';
import { ActivityIndicator, Alert, RefreshControl, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { ItemCard } from '@/components/portfolio/item-card';
import { openItem } from '@/components/portfolio/item-list';
import { NeedsConnection } from '@/components/portfolio/needs-connection';
import { StatusBadge } from '@/components/portfolio/status-badge';
import { ProblemBanner } from '@/components/problem-banner';
import { Button, Card, EmptyState, Screen, Text } from '@/components/ui';
import { ApiRequestError } from '@/lib/api-error';
import { COLLECTION_TYPE_LABEL, VISIBILITY_LABEL } from '@/lib/portfolio/labels';
import { needsConnection } from '@/lib/portfolio/model';
import { refreshPortfolio, useCollection } from '@/lib/portfolio/queries';
import { changeCollection, deleteCollection } from '@/lib/portfolio/requests';
import type { CollectionAction } from '@/lib/portfolio/types';
import { useAppTheme } from '@/lib/theme/theme-provider';

/**
 * One collection, for the student, a guardian or a notification link. Every button comes from the collection's own
 * `capabilities`; the pieces are exactly those the API lists for this viewer. Reviewing a collection is a web task.
 */
export default function CollectionScreen() {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const queryClient = useQueryClient();
  const { collectionId, schoolId } = useLocalSearchParams<{ collectionId: string; schoolId?: string }>();
  const query = useCollection(schoolId, collectionId);
  const [busy, setBusy] = useState<string | null>(null);
  const [problem, setProblem] = useState<unknown>(null);
  const collection = query.data;

  if (!collection) {
    const missing = query.error instanceof ApiRequestError && (query.error.status === 404 || query.error.status === 403);
    return (
      <Screen edges={['bottom']}>
        {query.fetchStatus === 'paused' || needsConnection(query.error) ? (
          <NeedsConnection onRetry={() => void query.refetch()} />
        ) : query.isPending ? (
          <ActivityIndicator color={colors.primary} />
        ) : query.error && !missing ? (
          <ProblemBanner error={query.error} fallbackTitle={t('mobile.portfolio.loadFailedTitle')} fallbackBody={t('mobile.portfolio.loadFailedBody')} onRetry={() => void query.refetch()} />
        ) : (
          <EmptyState icon={{ ios: 'square.stack', android: 'collections_bookmark' }} title={t('mobile.portfolio.collections.notFoundTitle')} body={t('mobile.portfolio.collections.notFoundBody')}>
            <Button label={t('common.back')} onPress={() => (router.canGoBack() ? router.back() : router.replace('/'))} />
          </EmptyState>
        )}
      </Screen>
    );
  }

  const can = collection.capabilities;
  const { id, schoolId: school } = collection;

  async function run(name: string, call: () => Promise<unknown>, after?: () => void) {
    if (busy) return;
    setBusy(name);
    setProblem(null);
    try {
      await call();
      after?.();
      await refreshPortfolio(queryClient);
    } catch (error) {
      setProblem(error);
    } finally {
      setBusy(null);
    }
  }
  const change = (action: CollectionAction) => void run(action, () => changeCollection(school, id, action));
  function confirm(title: string, body: string, label: string, onPress: () => void) {
    Alert.alert(title, body, [
      { text: t('common.cancel'), style: 'cancel' },
      { text: label, style: 'destructive', onPress },
    ]);
  }

  return (
    <Screen scroll edges={['bottom']} refreshControl={<RefreshControl refreshing={query.isRefetching} onRefresh={() => void query.refetch()} tintColor={colors.primary} />} contentStyle={{ gap: spacing[4] }}>
      <View style={{ gap: spacing[2] }}>
        <Text variant="title">{collection.title?.trim() || t('mobile.portfolio.untitled')}</Text>
        {collection.student.displayName ? <Text>{collection.student.displayName}</Text> : null}
        <Text variant="caption">{t(COLLECTION_TYPE_LABEL[collection.collectionType])}</Text>
        <StatusBadge status={collection.status} />
        <Text variant="caption">{t('mobile.portfolio.item.audience', { audience: t(VISIBILITY_LABEL[collection.effectiveVisibility]) })}</Text>
      </View>
      {collection.description ? <Text>{collection.description}</Text> : null}
      {collection.reviewNote ? (
        <Card>
          <Text variant="label">{t('mobile.portfolio.item.noteTitle')}</Text>
          <Text>{collection.reviewNote}</Text>
        </Card>
      ) : null}
      {(collection.items ?? []).map((item) => (
        <ItemCard key={item.id} item={item} onPress={openItem} />
      ))}
      {(collection.items?.length ?? 0) === 0 ? <Text variant="caption">{t('mobile.portfolio.collections.noPieces')}</Text> : null}
      {problem ? <ProblemBanner error={problem} fallbackTitle={t('mobile.portfolio.item.actionFailedTitle')} fallbackBody={t('mobile.portfolio.item.actionFailedBody')} /> : null}
      <View style={{ gap: spacing[2] }}>
        {can.canEdit ? <Button label={t('mobile.portfolio.item.edit')} onPress={() => router.push({ pathname: '/portfolio/collection-form', params: { schoolId: school, collectionId: id } })} /> : null}
        {can.canSubmit ? <Button variant="secondary" label={t('mobile.portfolio.compose.submit')} loading={busy === 'submit'} onPress={() => change('submit')} /> : null}
        {can.canReopen ? (
          <Button variant="ghost" label={t('mobile.portfolio.collections.reopen')} loading={busy === 'reopen'} onPress={() => confirm(t('mobile.portfolio.collections.reopen'), t('mobile.portfolio.collections.reopenBody'), t('mobile.portfolio.collections.reopen'), () => change('reopen'))} />
        ) : null}
        {can.canArchive ? (
          <Button variant="ghost" label={t('mobile.portfolio.item.archive')} loading={busy === 'archive'} onPress={() => confirm(t('mobile.portfolio.item.archive'), t('mobile.portfolio.collections.archiveBody'), t('mobile.portfolio.item.archive'), () => change('archive'))} />
        ) : null}
        {can.canUnarchive ? <Button variant="ghost" label={t('mobile.portfolio.item.unarchive')} loading={busy === 'unarchive'} onPress={() => change('unarchive')} /> : null}
        {can.canDelete ? (
          <Button
            variant="destructive"
            label={t('mobile.portfolio.item.delete')}
            loading={busy === 'delete'}
            onPress={() => confirm(t('mobile.portfolio.item.delete'), t('mobile.portfolio.collections.deleteBody'), t('mobile.portfolio.item.delete'), () => void run('delete', () => deleteCollection(school, id), () => router.back()))}
          />
        ) : null}
      </View>
    </Screen>
  );
}
