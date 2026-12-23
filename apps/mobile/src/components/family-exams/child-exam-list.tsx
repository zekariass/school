import { router } from 'expo-router';
import { ActivityIndicator, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { ProblemBanner } from '@/components/problem-banner';
import { Button, Card, EmptyState, SectionLabel, Tag, Text } from '@/components/ui';
import { useFormatInstant } from '@/lib/calendar/use-format-instant';
import { isOfflineError, isRefused } from '@/lib/family-exams/errors';
import { ATTEMPT_NOTE_LABEL, EXAM_STATE_LABEL, attemptNote, familyExamActions, splitExams, type FamilyExamCard } from '@/lib/family-exams/model';
import { useChildExamCards } from '@/lib/family-exams/queries';
import { useAppTheme } from '@/lib/theme/theme-provider';

const ICON = { ios: 'doc.text', android: 'assignment' } as const;

/**
 * One child's online exams in one school, as the API sends them to a guardian: when they are, whether the child sat them and, only
 * when the API says so, the published results and the released answers. Read only; nothing of a paper, a code or a mark is here.
 */
export function ChildExamList({ schoolId, studentId }: { schoolId: string; studentId: string }) {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const { query, cards } = useChildExamCards(schoolId, studentId);

  if (query.isError && isRefused(query.error)) return <EmptyState icon={ICON} title={t('mobile.familyExams.title')} body={t('mobile.familyExams.off')} />;
  if (query.isError && cards.length === 0) {
    return isOfflineError(query.error) ? (
      <EmptyState icon={{ ios: 'wifi.slash', android: 'wifi_off' }} title={t('mobile.familyExams.offline.title')} body={t('mobile.familyExams.offline.body')}>
        <Button variant="ghost" label={t('common.retry')} onPress={() => void query.refetch()} />
      </EmptyState>
    ) : (
      <ProblemBanner error={query.error} fallbackTitle={t('mobile.familyExams.loadFailed')} fallbackBody={t('mobile.familyExams.tryAgain')} onRetry={() => void query.refetch()} />
    );
  }
  if (cards.length === 0) {
    if (query.isPending) return <ActivityIndicator color={colors.primary} />;
    return <EmptyState icon={ICON} title={t('mobile.familyExams.title')} body={t('mobile.familyExams.empty')} />;
  }

  const { upcoming, past } = splitExams(cards);
  return (
    <View style={{ gap: spacing[4] }}>
      {upcoming.length > 0 ? <Group title={t('mobile.familyExams.upcoming')} cards={upcoming} schoolId={schoolId} studentId={studentId} /> : null}
      {past.length > 0 ? <Group title={t('mobile.familyExams.past')} cards={past} schoolId={schoolId} studentId={studentId} /> : null}
      {query.hasNextPage ? <Button fullWidth={false} variant="ghost" label={t('mobile.familyExams.more')} loading={query.isFetchingNextPage} onPress={() => void query.fetchNextPage()} /> : null}
    </View>
  );
}

function Group({ title, cards, schoolId, studentId }: { title: string; cards: readonly FamilyExamCard[]; schoolId: string; studentId: string }) {
  const { spacing } = useAppTheme();
  return (
    <View style={{ gap: spacing[3] }}>
      <SectionLabel label={title} />
      {cards.map((card) => (
        <ExamCardView key={card.sittingId} card={card} schoolId={schoolId} studentId={studentId} />
      ))}
    </View>
  );
}

function ExamCardView({ card, schoolId, studentId }: { card: FamilyExamCard; schoolId: string; studentId: string }) {
  const t = useTranslations();
  const format = useFormatInstant(card.timeZone);
  const actions = familyExamActions(card);
  return (
    <Card>
      <View style={{ flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between', gap: 8 }}>
        <Text variant="caption" numberOfLines={1} style={{ flex: 1 }}>
          {[t(ATTEMPT_NOTE_LABEL[attemptNote(card)]), card.subjectName].filter(Boolean).join(' · ')}
        </Text>
        <Tag label={t(EXAM_STATE_LABEL[card.state])} tone={card.state === 'OPEN' ? 'success' : card.state === 'SCHEDULED' ? 'info' : 'neutral'} />
      </View>
      <Text variant="heading">{card.title}</Text>
      <Text variant="caption">{t('mobile.familyExams.opens', { time: format(card.opensAt) })}</Text>
      <Text variant="caption">{t('mobile.familyExams.closes', { time: format(card.closesAt) })}</Text>
      <Text variant="caption">{t('mobile.familyExams.duration', { minutes: card.durationMinutes })}</Text>
      {actions.review ? (
        <Button variant="secondary" label={t('mobile.familyExams.seeAnswers')} onPress={() => router.push({ pathname: '/quizzes/review/[quizId]', params: { quizId: card.quizId, schoolId, studentId } })} />
      ) : null}
      {actions.results ? (
        <Button variant="ghost" label={t('mobile.familyExams.results')} onPress={() => router.push({ pathname: '/grading/results', params: { studentId, schoolId } })} />
      ) : null}
    </Card>
  );
}
