import { router } from 'expo-router';
import { useCallback, type ReactElement, type ReactNode } from 'react';
import { ActivityIndicator, FlatList, RefreshControl, View, type FlatListProps } from 'react-native';
import { SafeAreaView, type Edge } from 'react-native-safe-area-context';
import { useTranslations } from 'use-intl';

import { useListWindow } from '@/lib/data-saver/use-data-saver';
import { markPostSeen } from '@/lib/feed/requests';
import type { PostView } from '@/lib/feed/types';
import { useAppTheme } from '@/lib/theme/theme-provider';
import type { UseInfiniteQueryResult } from '@tanstack/react-query';

import { ProblemBanner } from '../problem-banner';
import { Button, EmptyState, Text } from '../ui';

import { PostCard } from './post-card';
import { usePostMenu } from './post-menu';
import { FAB_CLEARANCE, FEED_BAND, SCREEN_INSET } from '@/lib/theme/layout';

/** Posts already reported as seen in this session (ids only, bounded): the API counts a viewer once anyway. */
const seen = new Set<string>();
const SEEN_LIMIT = 500;

const VIEWABILITY = { itemVisiblePercentThreshold: 60, minimumViewTime: 800 } as const;

export function openPost(post: Pick<PostView, 'id' | 'schoolId'>) {
  router.push({ pathname: '/feed/post/[postId]', params: { postId: post.id, schoolId: post.schoolId } });
}

/** The post with its comment field ready to type in. */
export function openReply(post: Pick<PostView, 'id' | 'schoolId'>) {
  router.push({ pathname: '/feed/post/[postId]', params: { postId: post.id, schoolId: post.schoolId, reply: '1' } });
}

export interface FeedListProps {
  query: UseInfiniteQueryResult<unknown, Error>;
  posts: PostView[];
  /** Full-width, above everything and scrolling with the list: the feed's header and its tab strip. */
  band?: ReactElement | null;
  /** Above the first post (story strip, actions). */
  header?: ReactElement | null;
  /** Shown when there are no posts at all. */
  empty: { icon: { ios: string; android: string }; title: string; body: string; action?: ReactNode };
  translationEnabled?: boolean;
  timeZone?: string | undefined;
  edges?: readonly Edge[];
  /** Replaces the default card (the approval queue draws its own). */
  renderPost?: (post: PostView, menu: ReturnType<typeof usePostMenu>['onMenu']) => ReactElement;
  /** Extra pull-to-refresh work (stories, capabilities). */
  onRefresh?: () => Promise<unknown> | void;
  /** Class names by id, from the caller's own lists, shown in each post's header. */
  classNames?: Readonly<Record<string, string>>;
  /** A "+" floats over the list: leave room for it at the end. */
  withFab?: boolean;
}

/**
 * The shared feed list: a virtualised FlatList (a few cards rendered at a time), pull to refresh, the next page when the end
 * nears (keyset cursors, bounded), an honest error with retry that keeps what is already shown, and "seen" tracking of cards
 * that stay on screen. Nothing here is persisted.
 */
export function FeedList({ query, posts, band, header, empty, translationEnabled, timeZone, edges = [], renderPost, onRefresh, classNames, withFab = false }: FeedListProps) {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const listWindow = useListWindow({ windowSize: 7, maxToRenderPerBatch: 4 });
  const { onMenu, element } = usePostMenu();

  // Must keep the same identity for the life of the list.
  const onViewable = useCallback<NonNullable<FlatListProps<PostView>['onViewableItemsChanged']>>(({ viewableItems }) => {
    for (const token of viewableItems) {
      const post = token.item;
      if (!post || post.status !== 'PUBLISHED' || seen.has(post.id)) continue;
      if (seen.size >= SEEN_LIMIT) seen.clear();
      seen.add(post.id);
      markPostSeen(post.schoolId, post.id).catch(() => seen.delete(post.id));
    }
  }, []);

  const refresh = useCallback(async () => {
    await Promise.all([query.refetch(), onRefresh?.()]);
  }, [onRefresh, query]);

  const loadingFirst = query.isPending;
  return (
    <SafeAreaView edges={edges} style={{ flex: 1, backgroundColor: colors.background }}>
      <FlatList
        data={posts}
        keyExtractor={(post) => post.id}
        renderItem={({ item }) =>
          renderPost ? (
            renderPost(item, onMenu)
          ) : (
            <PostCard
              post={item}
              translationEnabled={translationEnabled ?? false}
              timeZone={timeZone}
              className={item.classId ? classNames?.[item.classId] : undefined}
              onOpen={openPost}
              onReply={openReply}
              onMenu={onMenu}
            />
          )
        }
        ListHeaderComponent={
          band || header ? (
            <View>
              {band}
              {header ? <View style={{ paddingHorizontal: SCREEN_INSET, paddingVertical: spacing[3] }}>{header}</View> : null}
              {header && posts.length > 0 ? <Band /> : null}
            </View>
          ) : undefined
        }
        contentContainerStyle={{ flexGrow: 1, paddingBottom: withFab ? FAB_CLEARANCE : spacing[4] }}
        refreshControl={
          <RefreshControl
            refreshing={query.isRefetching && !query.isFetchingNextPage}
            onRefresh={() => void refresh()}
            tintColor={colors.brand}
          />
        }
        ItemSeparatorComponent={Band}
        onEndReachedThreshold={0.6}
        onEndReached={() => {
          if (query.hasNextPage && !query.isFetchingNextPage) void query.fetchNextPage();
        }}
        onViewableItemsChanged={onViewable}
        viewabilityConfig={VIEWABILITY}
        initialNumToRender={3}
        maxToRenderPerBatch={listWindow.maxToRenderPerBatch}
        windowSize={listWindow.windowSize}
        removeClippedSubviews
        keyboardShouldPersistTaps="handled"
        ListEmptyComponent={
          <View style={{ flex: 1, paddingHorizontal: SCREEN_INSET, paddingVertical: spacing[4] }}>
          {loadingFirst ? (
            <View style={{ paddingVertical: spacing[8] }}>
              <ActivityIndicator color={colors.primary} />
            </View>
          ) : query.isError ? (
            <ProblemBanner
              error={query.error}
              fallbackTitle={t('mobile.feed.loadFailedTitle')}
              fallbackBody={t('mobile.feed.loadFailedBody')}
              onRetry={() => void query.refetch()}
            />
          ) : (
            <EmptyState icon={empty.icon} title={empty.title} body={empty.body}>
              {empty.action}
            </EmptyState>
          )}
          </View>
        }
        ListFooterComponent={
          query.isFetchingNextPage ? (
            <ActivityIndicator color={colors.primary} style={{ paddingVertical: spacing[4] }} />
          ) : query.isError && posts.length > 0 ? (
            <View style={{ gap: spacing[2], paddingVertical: spacing[2], paddingHorizontal: SCREEN_INSET }}>
              <Text tone="muted">{t('mobile.feed.nextPageFailed')}</Text>
              <Button variant="ghost" fullWidth={false} label={t('common.retry')} onPress={() => void query.fetchNextPage()} />
            </View>
          ) : posts.length > 0 && !query.hasNextPage ? (
            <Text variant="caption" style={{ textAlign: 'center', paddingVertical: spacing[3] }}>
              {t('mobile.feed.endOfFeed')}
            </Text>
          ) : undefined
        }
      />
      {element}
    </SafeAreaView>
  );
}

/** The thin muted band between two posts, edge to edge. */
function Band() {
  const { colors } = useAppTheme();
  return <View accessibilityElementsHidden importantForAccessibility="no-hide-descendants" style={{ height: FEED_BAND, backgroundColor: colors.muted }} />;
}
