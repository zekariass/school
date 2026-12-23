import { ActivityIndicator, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { usePublicReviews } from '@/lib/reviews/queries';
import type { DirectoryRating } from '@/lib/reviews/types';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Failure } from '../tutor-directory/states';
import { Button, Text } from '../ui';

import { ReviewCard } from './review-card';

/**
 * The reviews of a tutor on the public profile, newest first, a page at a time. The section exists only while the profile carries a
 * `rating` (the API sends none below its minimum or while reviews are off), so nothing is asked and nothing is drawn otherwise. A
 * review shows the author's role label, the learner's curriculum level (or age group) and the subject, the stars, the words as plain
 * text and the tutor's one reply: never a name. Each has Report. The words live in the memory-only `tutoring` root. The average and
 * the count are in the profile's header (`RatingSummary`), not repeated here.
 */
export function ProfileReviews({ tutorId, rating }: { tutorId: string | undefined; rating: DirectoryRating | undefined }) {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const reviews = usePublicReviews(tutorId, !!rating);
  if (!rating) return null;
  const items = reviews.data?.pages.flatMap((page) => page.items) ?? [];
  return (
    <View style={{ gap: spacing[3] }} accessibilityLabel={t('mobile.reviews.profile.title')}>
      <Text variant="heading">{t('mobile.reviews.profile.title')}</Text>
      {reviews.isPending && reviews.fetchStatus !== 'paused' ? <ActivityIndicator color={colors.primary} /> : null}
      {reviews.isError && !reviews.data ? <Failure error={reviews.error} fallback={t('mobile.reviews.profile.loadFailed')} onRetry={() => void reviews.refetch()} /> : null}
      {items.map((review) => (
        <ReviewCard key={review.id} review={review} reportable />
      ))}
      {reviews.isError && reviews.data ? <Failure error={reviews.error} fallback={t('mobile.reviews.profile.loadFailed')} onRetry={() => void reviews.fetchNextPage()} /> : null}
      {reviews.hasNextPage && !reviews.isError ? <Button fullWidth={false} variant="ghost" label={t('mobile.tutorDirectory.more')} loading={reviews.isFetchingNextPage} onPress={() => void reviews.fetchNextPage()} /> : null}
    </View>
  );
}
