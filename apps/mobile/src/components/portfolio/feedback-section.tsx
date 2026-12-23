import { ActivityIndicator, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { useFormatInstant } from '@/lib/calendar/use-format-instant';
import { useFeedback } from '@/lib/portfolio/queries';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { ProblemBanner } from '../problem-banner';
import { Button, Card, Text } from '../ui';

/** The teacher's formal feedback on an item, to read: shown when the API counts some for this viewer. Plain text only. */
export function FeedbackSection({ schoolId, itemId }: { schoolId: string; itemId: string }) {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const formatInstant = useFormatInstant();
  const { query, feedback } = useFeedback(schoolId, itemId);

  return (
    <View style={{ gap: spacing[3] }}>
      <Text variant="heading" accessibilityRole="header">
        {t('mobile.portfolio.feedback.title')}
      </Text>
      {query.isPending ? <ActivityIndicator color={colors.primary} /> : null}
      {query.isError ? (
        <ProblemBanner error={query.error} fallbackTitle={t('mobile.portfolio.loadFailedTitle')} fallbackBody={t('mobile.portfolio.loadFailedBody')} onRetry={() => void query.refetch()} />
      ) : null}
      {feedback.map((entry) => (
        <Card key={entry.id}>
          <Text variant="caption">{[entry.authorName, formatInstant(entry.createdAt)].filter(Boolean).join(' · ')}</Text>
          {entry.body ? <Text>{entry.body}</Text> : null}
          {entry.rubricTitle ? <Text variant="label">{entry.rubricTitle}</Text> : null}
          {entry.scores.map((score) => (
            <View key={score.criterionId}>
              <Text variant="label">{score.criterionTitle}</Text>
              <Text>{t('mobile.portfolio.feedback.level', { level: score.levelLabel, points: score.points, max: score.maxPoints })}</Text>
              {score.comment ? <Text variant="caption">{score.comment}</Text> : null}
            </View>
          ))}
          {entry.score !== undefined && entry.maxScore !== undefined ? <Text variant="label">{t('mobile.portfolio.feedback.total', { score: entry.score, max: entry.maxScore })}</Text> : null}
        </Card>
      ))}
      {query.hasNextPage ? <Button fullWidth={false} variant="ghost" label={t('mobile.portfolio.collections.more')} loading={query.isFetchingNextPage} onPress={() => void query.fetchNextPage()} /> : null}
    </View>
  );
}
