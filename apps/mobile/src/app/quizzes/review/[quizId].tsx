import { useLocalSearchParams } from 'expo-router';
import { ActivityIndicator } from 'react-native';
import { useTranslations } from 'use-intl';

import { ProblemBanner } from '@/components/problem-banner';
import { NeedsConnection } from '@/components/quizzes/needs-connection';
import { ReviewContent } from '@/components/quizzes/review-content';
import { Screen } from '@/components/ui';
import { isOfflineError } from '@/lib/quizzes/errors';
import { useReview } from '@/lib/quizzes/queries';
import { useAppTheme } from '@/lib/theme/theme-provider';

/**
 * The released review of one quiz (the student's own, or a guardian's child named by `studentId`). The API serves it only after the answers are released, and records each read; it is held
 * only while this screen is open. A refusal is shown in the API's own words.
 */
export default function QuizReview() {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const { quizId, schoolId, studentId } = useLocalSearchParams<{ quizId: string; schoolId: string; studentId?: string }>();
  const query = useReview(schoolId, quizId, studentId);

  return (
    <Screen scroll edges={['bottom']} contentStyle={{ gap: spacing[4] }}>
      {query.data ? (
        <ReviewContent review={query.data} schoolId={schoolId} forChild={!!studentId} />
      ) : query.isError && !isOfflineError(query.error) ? (
        <ProblemBanner error={query.error} fallbackTitle={t('family.quizzes.review.unavailable')} fallbackBody={t('mobile.quizzes.tryAgain')} onRetry={() => void query.refetch()} />
      ) : query.isError || query.fetchStatus === 'paused' ? (
        <NeedsConnection onRetry={() => void query.refetch()} />
      ) : (
        <ActivityIndicator color={colors.primary} />
      )}
    </Screen>
  );
}
