import { router } from 'expo-router';
import { ActivityIndicator, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { useFormatInstant } from '@/lib/calendar/use-format-instant';
import { usePlaceOfSchool } from '@/lib/country/place';
import { isOfflineError, isQuizOff, isRefused } from '@/lib/quizzes/errors';
import { CARD_STATE_LABEL, guardianCardActions } from '@/lib/quizzes/model';
import { useQuizCards } from '@/lib/quizzes/queries';
import type { QuizCard } from '@/lib/quizzes/types';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { ProblemBanner } from '../problem-banner';
import { Button, Card, EmptyState, Tag, Text } from '../ui';

import { NeedsConnection } from './needs-connection';

const ICON = { ios: 'questionmark.circle', android: 'quiz' } as const;

/**
 * One child's quizzes in one school, as the API sends them to a guardian (those whose marks are published). Read only: the
 * buttons lead to the published results and, when the API says so, the released review.
 */
export function GuardianQuizList({ schoolId, studentId }: { schoolId: string; studentId: string }) {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const { query, cards } = useQuizCards(schoolId, studentId);

  if (query.isError && isQuizOff(query.error)) return <EmptyState icon={ICON} title={t('family.quizzes.title')} body={t('family.quizzes.off')} />;
  // Access that ended removes what was shown; a lost connection keeps what this screen already loaded.
  if (query.isError && (isRefused(query.error) || cards.length === 0)) {
    return isOfflineError(query.error) ? (
      <NeedsConnection onRetry={() => void query.refetch()} />
    ) : (
      <ProblemBanner error={query.error} fallbackTitle={t('family.quizzes.loadFailed')} fallbackBody={t('mobile.quizzes.tryAgain')} onRetry={() => void query.refetch()} />
    );
  }
  if (cards.length === 0) {
    if (query.isPending) return query.fetchStatus === 'paused' ? <NeedsConnection onRetry={() => void query.refetch()} /> : <ActivityIndicator color={colors.primary} />;
    return <EmptyState icon={ICON} title={t('family.quizzes.title')} body={t('mobile.quizzes.guardian.empty')} />;
  }

  return (
    <View style={{ gap: spacing[3] }}>
      {cards.map((card) => (
        <GuardianQuizCard key={card.quizId} schoolId={schoolId} studentId={studentId} card={card} />
      ))}
      {query.hasNextPage ? <Button fullWidth={false} variant="ghost" label={t('mobile.quizzes.more')} loading={query.isFetchingNextPage} onPress={() => void query.fetchNextPage()} /> : null}
    </View>
  );
}

const STATE_TONE = { NOT_OPEN: 'neutral', OPEN: 'success', CLOSED: 'neutral' } as const satisfies Record<QuizCard['state'], 'neutral' | 'success'>;

function GuardianQuizCard({ schoolId, studentId, card }: { schoolId: string; studentId: string; card: QuizCard }) {
  const t = useTranslations();
  const format = useFormatInstant(usePlaceOfSchool(schoolId)?.timeZone);
  const actions = guardianCardActions(card);
  return (
    <Card>
      <View style={{ flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between', gap: 8 }}>
        <Text variant="caption" numberOfLines={1} style={{ flex: 1 }}>
          {card.subjectName ?? ''}
        </Text>
        <Tag label={t(CARD_STATE_LABEL[card.state])} tone={STATE_TONE[card.state]} />
      </View>
      <Text variant="heading">{card.title}</Text>
      {card.closesAt ? <Text variant="caption">{t('family.quizzes.closes', { time: format(card.closesAt) })}</Text> : null}
      <Text variant="caption">{t('family.quizzes.attemptsUsed', { used: card.attemptsUsed, allowed: card.attemptsAllowed })}</Text>
      {actions.review ? (
        <Button variant="secondary" label={t('family.quizzes.seeAnswers')} onPress={() => router.push({ pathname: '/quizzes/review/[quizId]', params: { quizId: card.quizId, schoolId, studentId } })} />
      ) : null}
      {actions.results ? (
        <Button variant="ghost" label={t('family.quizzes.results')} onPress={() => router.push({ pathname: '/grading/results', params: { studentId, schoolId } })} />
      ) : null}
    </Card>
  );
}
