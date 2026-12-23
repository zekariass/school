import { router } from 'expo-router';
import { ActivityIndicator, FlatList, RefreshControl, View } from 'react-native';
import { SafeAreaView } from 'react-native-safe-area-context';
import { useTranslations } from 'use-intl';

import { InquiryRow } from '@/components/tutor-inquiries/inquiry-row';
import { Failure, NeedsConnection, NothingHere } from '@/components/tutor-inquiries/states';
import { Button, EmptyState, Text } from '@/components/ui';
import { ApiRequestError } from '@/lib/api-error';
import { useClock } from '@/lib/feed/use-clock';
import { useInquiries, useInquiryCapabilities } from '@/lib/tutor-inquiries/queries';
import { useAppTheme } from '@/lib/theme/theme-provider';
import { SCREEN_INSET } from '@/lib/theme/layout';

/**
 * The tutor conversations of this person, newest first: the ones a family started and the ones a tutor was asked, each row with
 * the API's own role and status. A person for whom the API has no tutor inquiries at all (a child account) meets "nothing here".
 * Memory only; the list refreshes by itself while the socket is down.
 */
export default function TutorInquiryList() {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const capabilities = useInquiryCapabilities();
  const { query, items } = useInquiries();
  const now = useClock(60_000);

  const gone = query.error instanceof ApiRequestError && query.error.status === 404;
  if (gone) {
    return (
      <SafeAreaView edges={['bottom']} style={{ flex: 1, backgroundColor: colors.background, padding: spacing[5], paddingHorizontal: SCREEN_INSET }}>
        <NothingHere onBack={() => (router.canGoBack() ? router.back() : router.replace('/'))} />
      </SafeAreaView>
    );
  }

  const tutor = capabilities.data?.isTutor === true;
  return (
    <SafeAreaView edges={['bottom']} style={{ flex: 1, backgroundColor: colors.background }}>
      <FlatList
        data={items}
        keyExtractor={(item) => item.id}
        renderItem={({ item }) => (
          <View style={{ paddingHorizontal: SCREEN_INSET, paddingBottom: spacing[2] }}>
            <InquiryRow item={item} now={now} />
          </View>
        )}
        ListHeaderComponent={
          <View style={{ padding: spacing[5], paddingHorizontal: SCREEN_INSET, gap: spacing[3] }}>
            <Text tone="muted">{tutor ? t('mobile.tutorInquiries.inbox.introTutor') : t('mobile.tutorInquiries.inbox.intro')}</Text>
            <Button fullWidth={false} variant="secondary" label={t('mobile.tutorInquiries.inbox.blocked')} onPress={() => router.push('/tutor-inquiries/blocked')} />
          </View>
        }
        contentContainerStyle={{ flexGrow: 1, paddingBottom: spacing[6] }}
        refreshControl={<RefreshControl refreshing={query.isRefetching && !query.isFetchingNextPage} onRefresh={() => void query.refetch()} tintColor={colors.primary} />}
        onEndReachedThreshold={0.6}
        onEndReached={() => {
          if (query.hasNextPage && !query.isFetchingNextPage) void query.fetchNextPage();
        }}
        initialNumToRender={8}
        windowSize={7}
        ListEmptyComponent={
          query.isPending ? (
            query.fetchStatus === 'paused' ? (
              <View style={{ flex: 1, paddingHorizontal: SCREEN_INSET }}>
                <NeedsConnection onRetry={() => void query.refetch()} />
              </View>
            ) : (
              <View style={{ paddingVertical: spacing[8] }}>
                <ActivityIndicator color={colors.primary} />
              </View>
            )
          ) : query.isError ? (
            <View style={{ paddingHorizontal: SCREEN_INSET }}>
              <Failure error={query.error} onRetry={() => void query.refetch()} />
            </View>
          ) : (
            <View style={{ flex: 1, paddingHorizontal: SCREEN_INSET }}>
              <EmptyState
                icon={{ ios: 'bubble.left.and.bubble.right.fill', android: 'forum' }}
                title={t('mobile.tutorInquiries.inbox.emptyTitle')}
                body={tutor ? t('mobile.tutorInquiries.inbox.emptyTutorBody') : t('mobile.tutorInquiries.inbox.emptyBody')}>
                {tutor ? null : <Button label={t('mobile.tutorInquiries.inbox.find')} onPress={() => router.push('/tutor-directory')} />}
              </EmptyState>
            </View>
          )
        }
        ListFooterComponent={
          query.isFetchingNextPage ? (
            <ActivityIndicator color={colors.primary} style={{ paddingVertical: spacing[4] }} />
          ) : query.isError && items.length > 0 ? (
            <View style={{ paddingHorizontal: SCREEN_INSET, gap: spacing[2] }}>
              <Text tone="muted">{t('mobile.tutorInquiries.inbox.nextPageFailed')}</Text>
              <Button variant="secondary" fullWidth={false} label={t('common.retry')} onPress={() => void query.fetchNextPage()} />
            </View>
          ) : undefined
        }
      />
    </SafeAreaView>
  );
}
