import { useState, type ReactNode } from 'react';
import { View } from 'react-native';
import { useTranslations } from 'use-intl';

import { useFormatCivilDate } from '@/lib/calendar/use-format-instant';
import { usePreferences } from '@/lib/preferences/preferences-provider';
import { authorLine, type AuthorFields } from '@/lib/reviews/rules';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { ReportSheet } from '../moderation/report-sheet';
import { Button, Text } from '../ui';

import { StarRow } from './stars';

/** What a review card draws: the same for the public list and the tutor's own (the tutor's `text` is passed as `body`). */
export interface ReviewCardData extends AuthorFields {
  id?: string | undefined;
  rating?: number | undefined;
  body?: string | undefined;
  createdAt?: string | undefined;
  edited?: boolean | undefined;
  reply?: { body?: string | undefined } | undefined;
}

/** "Parent · Grade 5 · Mathematics": the role label, the curriculum level or the age band, the subject. Never a name. */
export function useAuthorLine() {
  const t = useTranslations();
  const { locale } = usePreferences();
  return (review: AuthorFields) =>
    authorLine(review, locale, { parent: t('mobile.reviews.item.parent'), learner: t('mobile.reviews.item.learner'), ageBand: (band) => t(`mobile.lessons.tutor.ageBand.${band}`) });
}

/**
 * One review as the public (and the tutor) reads it: the stars, the date, who wrote it as a role label with a level and a subject,
 * the words as plain text (no links, no markup) and the tutor's one reply. "Report this review" opens the one `ReportSheet` with the
 * review's id (target `TUTOR_REVIEW`; nothing but the id leaves this component). `children` is the tutor's Reply button.
 */
export function ReviewCard({ review, reportable = false, children }: { review: ReviewCardData; reportable?: boolean; children?: ReactNode }) {
  const t = useTranslations();
  const { colors, radiusRoles, spacing } = useAppTheme();
  const formatDate = useFormatCivilDate();
  const who = useAuthorLine()(review);
  const [reporting, setReporting] = useState(false);
  const date = review.createdAt ? formatDate(review.createdAt.slice(0, 10)) : '';

  return (
    <View style={{ gap: spacing[2], padding: spacing[4], borderRadius: radiusRoles.card, borderWidth: 1, borderColor: colors.border, backgroundColor: colors.card }}>
      <View style={{ flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between', gap: spacing[2] }}>
        <StarRow value={review.rating} />
        {date ? <Text variant="caption">{date}</Text> : null}
      </View>
      {who ? <Text variant="label">{who}</Text> : null}
      {review.body ? <Text>{review.body}</Text> : null}
      {review.edited ? <Text variant="caption">{t('mobile.reviews.item.edited')}</Text> : null}
      {review.reply?.body ? (
        <View accessibilityRole="summary" style={{ gap: spacing[1], backgroundColor: colors.raised, borderRadius: radiusRoles.control, padding: spacing[3] }}>
          <Text variant="label">{t('mobile.reviews.item.reply')}</Text>
          <Text>{review.reply.body}</Text>
        </View>
      ) : null}
      {children}
      {reportable && review.id ? <Button variant="ghost" label={t('mobile.reviews.item.report')} onPress={() => setReporting(true)} /> : null}
      {reportable && review.id ? <ReportSheet target={reporting ? { type: 'TUTOR_REVIEW', id: review.id, schoolId: null } : null} onClose={() => setReporting(false)} /> : null}
    </View>
  );
}
