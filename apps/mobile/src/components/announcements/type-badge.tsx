import { useTranslations } from 'use-intl';

import { useAppTheme } from '@/lib/theme/theme-provider';
import { TYPE_LABEL } from '@/lib/announcements/labels';
import type { AnnouncementType } from '@/lib/announcements/types';

import { Tag } from '../ui';

/**
 * The type of an announcement as a tag with a word, never colour alone: "Important", "Urgent" or "Safety notice" (the status
 * tones add a dot and the border of the card is only a second cue). A normal announcement has no badge.
 */
export function TypeBadge({ type }: { type: AnnouncementType }) {
  const t = useTranslations();
  if (type === 'NORMAL') return null;
  return <Tag label={t(TYPE_LABEL[type])} tone={type === 'IMPORTANT' ? 'warning' : 'danger'} />;
}

/** The border colour of a card of this type (a second cue next to the badge). */
export function useTypeBorder(type: AnnouncementType, unread: boolean): string {
  const { colors } = useAppTheme();
  if (type === 'URGENT' || type === 'SAFETY') return colors.destructive;
  if (type === 'IMPORTANT') return colors.warning;
  return unread ? colors.primary : colors.border;
}
