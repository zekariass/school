import { Pressable, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { TYPE_LABEL } from '@/lib/announcements/labels';
import { isUnreadCard, needsAcknowledgementCard } from '@/lib/announcements/inbox';
import type { AnnouncementCard } from '@/lib/announcements/types';
import { useFormatInstant } from '@/lib/calendar/use-format-instant';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Tag, Text } from '../ui';

import { TypeBadge, useTypeBorder } from './type-badge';

/**
 * One announcement in a list: title, who and when, a short excerpt, and the state as words with an icon (new, please confirm,
 * confirmed, withdrawn, draft, scheduled). `showSchool` names the school when the person belongs to several.
 */
export function AnnouncementRow({ card, showSchool, authorView, onPress }: { card: AnnouncementCard; showSchool: boolean; authorView?: boolean; onPress: () => void }) {
  const t = useTranslations();
  const { colors, radiusRoles, spacing } = useAppTheme();
  const format = useFormatInstant();
  const unread = !authorView && isUnreadCard(card);
  const needsAck = !authorView && needsAcknowledgementCard(card);
  const border = useTypeBorder(card.type, unread);
  const withdrawn = card.status === 'WITHDRAWN';
  const when = card.status === 'SCHEDULED' && card.scheduledFor ? card.scheduledFor : (card.publishedAt ?? card.createdAt);

  const states: { key: string; text: string; tone: 'primary' | 'warning' | 'neutral' | 'success' | 'info' }[] = [];
  if (card.status === 'DRAFT') states.push({ key: 'draft', text: t('mobile.announcements.status.draft'), tone: 'neutral' });
  if (card.status === 'SCHEDULED') states.push({ key: 'scheduled', text: t('mobile.announcements.status.scheduled'), tone: 'info' });
  if (withdrawn) states.push({ key: 'withdrawn', text: t('mobile.announcements.status.withdrawn'), tone: 'neutral' });
  if (unread) states.push({ key: 'new', text: t('mobile.announcements.status.new'), tone: 'primary' });
  if (needsAck) states.push({ key: 'ack', text: t('mobile.announcements.status.needsAck'), tone: 'warning' });
  if (!authorView && card.requiresAcknowledgement && card.acknowledgedAt && card.status === 'PUBLISHED') {
    states.push({ key: 'done', text: t('mobile.announcements.status.confirmed'), tone: 'success' });
  }

  const label = [
    unread ? t('mobile.announcements.status.new') : null,
    t(TYPE_LABEL[card.type]),
    card.title,
    showSchool ? card.schoolName : null,
    card.authorName ? t('mobile.announcements.from', { name: card.authorName }) : null,
    format(when),
    ...states.filter((state) => state.key !== 'new').map((state) => state.text),
  ]
    .filter(Boolean)
    .join('. ');

  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={label}
      onPress={onPress}
      style={({ pressed }) => ({
        gap: spacing[2],
        padding: spacing[4],
        borderRadius: radiusRoles.card,
        backgroundColor: pressed ? colors.pressed : colors.card,
        borderWidth: unread || card.type !== 'NORMAL' ? 1.5 : 1,
        borderColor: border,
        opacity: withdrawn ? 0.75 : 1,
      })}>
      {card.type !== 'NORMAL' || states.length > 0 ? (
        <View style={{ flexDirection: 'row', flexWrap: 'wrap', gap: spacing[2] }}>
          <TypeBadge type={card.type} />
          {states.map((state) => (
            <Tag key={state.key} label={state.text} tone={state.tone} />
          ))}
        </View>
      ) : null}
      <Text variant="heading" numberOfLines={2} style={withdrawn ? { textDecorationLine: 'line-through' } : undefined}>
        {card.title}
      </Text>
      {card.excerpt && !withdrawn ? (
        <Text variant="callout" tone="muted" numberOfLines={2}>
          {card.excerpt}
        </Text>
      ) : null}
      <Text variant="caption" numberOfLines={2}>
        {[showSchool ? card.schoolName : null, card.authorName ? t('mobile.announcements.from', { name: card.authorName }) : null, format(when)].filter(Boolean).join(' · ')}
      </Text>
    </Pressable>
  );
}
