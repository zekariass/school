import { SymbolView } from 'expo-symbols';
import { useState, type ReactNode } from 'react';
import { Pressable, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { problemOf } from '@/lib/api-error';
import { useMe } from '@/lib/auth/use-me';
import { formatInstant } from '@/lib/calendar/format-instant';
import { useFormatInstant } from '@/lib/calendar/use-format-instant';
import {
  authorLabel,
  ageOf,
  BODY_PREVIEW_LINES,
  commentSection,
  isMine,
  overflowActions,
  photosHidden,
  photosWarning,
  postInstant,
  postVariant,
  roleChip,
  splitHeadline,
  type OverflowAction,
} from '@/lib/feed/post-model';
import { useReact } from '@/lib/feed/queries';
import { useClock } from '@/lib/feed/use-clock';
import type { PostView } from '@/lib/feed/types';
import { usePreferences } from '@/lib/preferences/preferences-provider';
import { useAppTheme } from '@/lib/theme/theme-provider';
import { translatePostText } from '@/lib/translation/requests';

import { Avatar } from '../avatar';
import { Notice, Tag, Text } from '../ui';
import { SCREEN_INSET } from '@/lib/theme/layout';
import { LinkedText } from '../announcements/linked-text';

import { TranslatableText } from '../translation/translatable-text';

import { MediaGrid } from './media-grid';
import { ReactionBar } from './reaction-bar';
import { StudentRow } from './student-row';
import { Tint } from './tint';

export interface PostCardProps {
  post: PostView;
  /** `detail` shows the whole text; `list` trims it and the card opens the post. */
  mode?: 'list' | 'detail';
  /** Whether the school offers "Translate" in the feed (from the feed's capabilities); hidden otherwise. */
  translationEnabled?: boolean;
  /** The school's zone: scheduled times are shown in it, never the phone's. */
  timeZone?: string | undefined;
  onOpen?: (post: PostView) => void;
  /** Opens the comment composer of the post (the reply field under it). */
  onReply?: (post: PostView) => void;
  /** The class the post belongs to, when the caller knows it from its own lists (shown before the time). */
  className?: string | undefined;
  onMenu?: (post: PostView, actions: OverflowAction[]) => void;
}

/**
 * A post across the full width of the screen (no card; the list separates posts with a muted band): who, when, the words, the
 * photos edge to edge, who is in them, reactions and comments, and a reply field. An achievement
 * has a trophy badge and its students as avatars with name chips; an activity carries a chip. Everything shown comes from the
 * payload as the API filtered it for this viewer; the card never guesses a name.
 */
export function PostCard({ post, mode = 'list', translationEnabled = false, timeZone, onOpen, onReply, className, onMenu }: PostCardProps) {
  const t = useTranslations();
  const { colors, radiusRoles, spacing, minTouchTarget } = useAppTheme();
  const format = useFormatInstant();
  const me = useMe();
  const react = useReact(post.schoolId);
  const now = useClock();
  const [width, setWidth] = useState(0);
  const [reactionError, setReactionError] = useState<string | null>(null);

  const label = authorLabel(post.author);
  const authorText = label.kind === 'name' ? label.name : t(`mobile.feed.author.${label.role}`);
  const chip = roleChip(post.author);
  const variant = postVariant(post);
  const age = ageOf(postInstant(post), now);
  const when =
    age.unit === 'now'
      ? t('mobile.feed.age.now')
      : age.unit === 'minutes'
        ? t('mobile.feed.age.minutes', { value: age.value })
        : age.unit === 'hours'
          ? t('mobile.feed.age.hours', { value: age.value })
          : format(postInstant(post));
  const actions = overflowActions(post);
  const commentCount = post.commentCount ?? 0;
  const mine = isMine(post, me.data?.id);
  const open = mode === 'list' && onOpen ? () => onOpen(post) : undefined;
  const inset = { paddingHorizontal: SCREEN_INSET };
  const comments = commentSection(post);
  const meta = [post.scope === 'SCHOOL' ? t('mobile.feed.schoolWide') : (className ?? null), when, post.editedAt ? t('mobile.feed.edited') : null].filter(Boolean).join(' · ');
  // Pinned and Activity sit in the line under the author (small icons with their words); rarer badges keep their own row.
  const marks: { key: string; text: string; icon: { ios: string; android: string } }[] = [];
  if (post.pinned) marks.push({ key: 'pinned', text: t('mobile.feed.pinned'), icon: PIN_ICON });
  if (variant.activityChip) marks.push({ key: 'activity', text: t('mobile.feed.type.ACTIVITY'), icon: ACTIVITY_ICON });

  return (
    <View style={{ gap: spacing[3], paddingVertical: spacing[3], backgroundColor: colors.card }} onLayout={(event) => setWidth(event.nativeEvent.layout.width)}>
      <View style={[inset, { flexDirection: 'row', alignItems: 'center', gap: spacing[3] }]}>
        {variant.achievement ? (
          <View
            accessibilityElementsHidden
            importantForAccessibility="no-hide-descendants"
            style={{ width: 40, height: 40, borderRadius: 20, overflow: 'hidden', alignItems: 'center', justifyContent: 'center' }}>
            <Tint color={colors.primary} opacity={0.16} />
            <SymbolView name={{ ios: 'trophy.fill', android: 'emoji_events', web: 'emoji_events' }} size={22} tintColor={colors.brand} />
          </View>
        ) : (
          <View accessibilityElementsHidden importantForAccessibility="no-hide-descendants">
            <Avatar
              mediaId={post.author.avatar?.id}
              name={authorText}
              seed={post.author.userId ?? post.author.role}
              size={40}
              maxInitials={1}
              memoryOnly
            />
          </View>
        )}
        <View style={{ flex: 1, gap: 2 }}>
          {variant.achievement ? (
            <Text variant="heading" numberOfLines={1} style={{ color: colors.brand }}>
              {t('mobile.feed.type.ACHIEVEMENT')}
            </Text>
          ) : (
            <View style={{ flexDirection: 'row', alignItems: 'center', gap: spacing[2] }}>
              <Text variant="label" numberOfLines={1} style={{ flexShrink: 1 }}>
                {authorText}
                {mine ? ` · ${t('mobile.feed.you')}` : ''}
              </Text>
              {chip ? <RoleChip text={t(`mobile.feed.author.${chip}`)} /> : null}
            </View>
          )}
          <View style={{ flexDirection: 'row', alignItems: 'center', gap: spacing[2] }}>
            {marks.map((mark) => (
              <View key={mark.key} style={{ flexDirection: 'row', alignItems: 'center', gap: 3 }}>
                <View accessibilityElementsHidden importantForAccessibility="no-hide-descendants">
                  <SymbolView name={{ ios: mark.icon.ios, android: mark.icon.android, web: mark.icon.android } as never} size={12} tintColor={colors.brand} />
                </View>
                <Text variant="caption" tone="primary" numberOfLines={1}>
                  {mark.text}
                </Text>
              </View>
            ))}
            <Text variant="caption" numberOfLines={1} style={{ flexShrink: 1 }}>
              {variant.achievement ? `${authorText}${mine ? ` · ${t('mobile.feed.you')}` : ''} · ${meta}` : meta}
            </Text>
          </View>
        </View>
        {actions.length > 0 && onMenu ? (
          <Pressable
            accessibilityRole="button"
            accessibilityLabel={t('mobile.feed.moreActions')}
            onPress={() => onMenu(post, actions)}
            hitSlop={6}
            style={{ width: minTouchTarget, height: minTouchTarget, alignItems: 'center', justifyContent: 'center' }}>
            <SymbolView name={{ ios: 'ellipsis', android: 'more_horiz', web: 'more_horiz' }} size={22} tintColor={colors.mutedForeground} />
          </Pressable>
        ) : null}
      </View>

      <View style={[inset, { gap: spacing[2] }]}>
        <Badges post={post} />
        <Notices post={post} timeZone={timeZone} />
      </View>

      {post.body ? <Translatable post={post} mode={mode} enabled={translationEnabled} onOpen={open ? () => open() : undefined} /> : null}
      {photosHidden(post) ? (
        <View
          accessibilityRole="text"
          style={{ marginHorizontal: SCREEN_INSET, padding: spacing[4], borderRadius: radiusRoles.card, backgroundColor: colors.raised, gap: spacing[3], flexDirection: 'row', alignItems: 'center' }}>
          <SymbolView name={{ ios: 'eye.slash', android: 'visibility_off', web: 'visibility_off' }} size={22} tintColor={colors.mutedForeground} />
          <View style={{ flex: 1 }}>
            <Text variant="label">{t('mobile.feed.withheld.title')}</Text>
            <Text variant="caption">{t('mobile.feed.withheld.body')}</Text>
          </View>
        </View>
      ) : (
        <MediaGrid media={post.media} width={width} />
      )}

      {variant.studentRow ? (
        <View style={inset}>
          <StudentRow tags={post.tags} />
        </View>
      ) : post.tags.length > 0 ? (
        <Text variant="caption" style={inset} accessibilityLabel={t('mobile.feed.tagsLine', { names: post.tags.map((tag) => tag.displayName).join(', ') })}>
          {t('mobile.feed.tagsLine', { names: post.tags.map((tag) => tag.displayName).join(', ') })}
        </Text>
      ) : null}

      {post.status === 'PUBLISHED' ? (
        <View style={[inset, { gap: spacing[1] }]}>
          <ReactionBar
            counts={post.reactionCounts}
            mine={post.myReaction}
            onReact={(next) => {
              setReactionError(null);
              react(post, next).catch((error) => setReactionError(problemOf(error)?.detail ?? t('mobile.feed.reactionFailed')));
            }}>
            {post.commentsEnabled ? (
              <Pressable
                accessibilityRole="button"
                accessibilityLabel={t('mobile.feed.commentsButton', { count: commentCount })}
                onPress={() => onOpen?.(post)}
                disabled={!onOpen || mode === 'detail'}
                style={{ minHeight: minTouchTarget, minWidth: 44, marginStart: 'auto', flexDirection: 'row', alignItems: 'center', justifyContent: 'center', gap: spacing[1] }}>
                <SymbolView name={{ ios: 'bubble.left', android: 'chat_bubble', web: 'chat_bubble' }} size={18} tintColor={colors.mutedForeground} />
                <Text variant="label" tone="muted">
                  {commentCount === 0
                    ? t('mobile.feed.commentAction')
                    : commentCount === 1
                      ? t('mobile.feed.commentsOne')
                      : t('mobile.feed.commentsMany', { count: commentCount })}
                </Text>
              </Pressable>
            ) : (
              <View accessible accessibilityRole="image" accessibilityLabel={t('mobile.feed.commentsOff')} style={{ minHeight: 36, minWidth: 36, alignItems: 'center', justifyContent: 'center' }}>
                <SymbolView name={{ ios: 'bubble.left.and.exclamationmark.bubble.right', android: 'comments_disabled', web: 'comments_disabled' } as never} size={16} tintColor={colors.mutedForeground} />
              </View>
            )}
          </ReactionBar>
          {reactionError ? (
            <Notice tone="danger" accessibilityLiveRegion="polite">
              {reactionError}
            </Notice>
          ) : null}
          {typeof post.seenCount === 'number' ? <Text variant="caption">{t('mobile.feed.seenCount', { count: post.seenCount })}</Text> : null}
          {mode === 'list' && onOpen && comments.viewAll > 0 ? (
            <Pressable accessibilityRole="button" onPress={() => onOpen(post)} style={{ minHeight: minTouchTarget, justifyContent: 'center', alignSelf: 'flex-start' }}>
              <Text variant="callout" tone="muted">
                {comments.viewAll === 1 ? t('mobile.feed.viewAllOne') : t('mobile.feed.viewAllMany', { count: comments.viewAll })}
              </Text>
            </Pressable>
          ) : null}
          {mode === 'list' && onReply && comments.reply ? <ReplyField onPress={() => onReply(post)} /> : null}
        </View>
      ) : null}
    </View>
  );
}

/** "Teacher", "Student": a small neutral tag beside the author's name. */
function RoleChip({ text }: { text: string }) {
  return <Tag label={text} />;
}

/** The post's words, with "Translate" when the school offers it (the shared control; a translation is always labelled). */
function Translatable({ post, mode, enabled, onOpen }: { post: PostView; mode: 'list' | 'detail'; enabled: boolean; onOpen: (() => void) | undefined }) {
  return (
    <View style={{ paddingHorizontal: SCREEN_INSET }}>
      <TranslatableText
        area="feed"
        schoolId={post.schoolId}
        allowed={enabled && post.status === 'PUBLISHED' && !!post.body?.trim()}
        itemKey={`post:${post.id}`}
        sourceLanguage={post.bodyLanguageCode ?? null}
        translate={(language) => translatePostText(post.schoolId, post.id, language)}
        text={post.body ?? ''}
        render={(text) => <PostBody text={text} mode={mode} onOpen={onOpen} />}
      />
    </View>
  );
}

/**
 * The words in the reading style. In a list they stop after a few lines with "Show more" (which opens them in place); a hidden
 * copy without the limit says how many lines there really are, the same way on both platforms.
 */
function PostBody({ text, mode, onOpen }: { text: string; mode: 'list' | 'detail'; onOpen: (() => void) | undefined }) {
  const t = useTranslations();
  const theme = useAppTheme();
  const [expanded, setExpanded] = useState(false);
  const [lines, setLines] = useState(0);
  // The body family's bold weight (Inter Bold, Noto Sans Ethiopic Bold in Amharic): the `button` style is that face; `heading` would be the rounded one.
  const bold = { fontFamily: theme.text('button').fontFamily };
  const limited = mode === 'list' && !expanded;
  // Presentation only: a short first line is set in the bold face. The text itself is shown exactly as it is.
  const split = splitHeadline(text);
  const words: ReactNode = split ? (
    <>
      <LinkedText text={split.headline} style={bold} />
      {split.separator}
      <LinkedText text={split.rest} />
    </>
  ) : (
    <LinkedText text={text} />
  );
  return (
    <View>
      <Pressable
        accessibilityRole={onOpen ? 'button' : undefined}
        accessibilityHint={onOpen ? t('mobile.feed.openPostHint') : undefined}
        onPress={onOpen}
        disabled={!onOpen}>
        <Text numberOfLines={limited ? BODY_PREVIEW_LINES : undefined} selectable={mode === 'detail'}>
          {words}
        </Text>
      </Pressable>
      {mode === 'list' ? (
        <View
          pointerEvents="none"
          accessibilityElementsHidden
          importantForAccessibility="no-hide-descendants"
          style={{ position: 'absolute', top: 0, start: 0, end: 0, opacity: 0 }}>
          <Text onTextLayout={(event) => setLines(event.nativeEvent.lines.length)}>{split ? <>{split.headline}{split.separator}{split.rest}</> : text}</Text>
        </View>
      ) : null}
      {limited && lines > BODY_PREVIEW_LINES ? (
        <Pressable accessibilityRole="button" onPress={() => setExpanded(true)} style={{ minHeight: theme.minTouchTarget, justifyContent: 'center', alignSelf: 'flex-start' }}>
          <Text variant="label" tone="primary">
            {t('mobile.feed.showMore')}
          </Text>
        </Pressable>
      ) : null}
    </View>
  );
}

/** The rounded "Write a comment" field under a post: it opens the post with the comment composer ready. */
function ReplyField({ onPress }: { onPress: () => void }) {
  const t = useTranslations();
  const { colors, spacing, minTouchTarget } = useAppTheme();
  const me = useMe();
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={t('mobile.feed.comments.write')}
      onPress={onPress}
      style={({ pressed }) => ({
        minHeight: minTouchTarget,
        flexDirection: 'row',
        alignItems: 'center',
        gap: spacing[2],
        paddingHorizontal: spacing[2],
        borderRadius: 12,
        backgroundColor: pressed ? colors.pressed : colors.raised,
      })}>
      <View accessibilityElementsHidden importantForAccessibility="no-hide-descendants">
        <Avatar mediaId={me.data?.avatar?.id} name={me.data?.displayName ?? ''} seed={me.data?.id} size={28} maxInitials={1} memoryOnly />
      </View>
      <Text variant="callout" tone="muted" numberOfLines={1} style={{ flex: 1 }}>
        {t('mobile.feed.comments.write')}
      </Text>
    </Pressable>
  );
}

const PIN_ICON = { ios: 'pin.fill', android: 'push_pin' } as const;
const ACTIVITY_ICON = { ios: 'calendar', android: 'event' } as const;

/** The rarer marks of a post on their own row: a family's contribution and a status other than published. */
function Badges({ post }: { post: PostView }) {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const items: { key: string; text: string; tone: 'primary' | 'warning' | 'danger' | 'neutral' }[] = [];
  if (post.contribution) items.push({ key: 'family', text: t('mobile.feed.familyContribution'), tone: 'primary' });
  if (post.status !== 'PUBLISHED') {
    const rejected = post.status === 'REJECTED' || post.status === 'HIDDEN';
    items.push({ key: 'status', text: t(`mobile.feed.status.${post.status}`), tone: rejected ? 'danger' : post.status === 'PENDING_APPROVAL' ? 'warning' : 'neutral' });
  }
  if (items.length === 0) return null;
  return (
    <View style={{ flexDirection: 'row', flexWrap: 'wrap', gap: spacing[2] }}>
      {items.map((item) => (
        <Tag key={item.key} label={item.text} tone={item.tone} />
      ))}
    </View>
  );
}

/** Why something is not live (the author sees this), and the warning that photos are hidden from everybody else. */
function Notices({ post, timeZone }: { post: PostView; timeZone: string | undefined }) {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const { locale, calendar } = usePreferences();
  const notices: { text: string; tone: 'neutral' | 'warning' | 'danger' }[] = [];
  if (post.status === 'REJECTED' && post.rejectionReason) notices.push({ text: t('mobile.feed.notice.rejected', { reason: post.rejectionReason }), tone: 'danger' });
  if (post.status === 'HIDDEN' && post.rejectionReason) notices.push({ text: t('mobile.feed.notice.hidden', { reason: post.rejectionReason }), tone: 'danger' });
  if (post.publishErrorCode) {
    const reason =
      post.publishErrorCode === 'feed.media_consent_missing'
        ? t('mobile.feed.publishError.consent')
        : post.publishErrorCode === 'feed.media_confirmation_required'
          ? t('mobile.feed.publishError.confirmation')
          : t('mobile.feed.publishError.other');
    notices.push({ text: t('mobile.feed.notice.notPublished', { reason }), tone: 'warning' });
  }
  if (post.status === 'PENDING_APPROVAL') notices.push({ text: t('mobile.feed.notice.pending'), tone: 'neutral' });
  if (photosWarning(post)) notices.push({ text: t('mobile.feed.notice.withheldForOthers'), tone: 'warning' });
  if (post.status === 'SCHEDULED' && post.scheduledFor) {
    notices.push({ text: t('mobile.feed.notice.scheduled', { when: formatInstant(post.scheduledFor, { locale, calendar, ...(timeZone ? { timeZone } : {}) }) }), tone: 'neutral' });
  }
  if (notices.length === 0) return null;
  return (
    <View style={{ gap: spacing[2] }} accessibilityRole="summary">
      {notices.map((notice) => (
        <Notice key={notice.text} tone={notice.tone}>
          {notice.text}
        </Notice>
      ))}
    </View>
  );
}
