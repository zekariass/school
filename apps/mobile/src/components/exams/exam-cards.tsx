import { router } from 'expo-router';
import { useEffect, useRef } from 'react';
import { ActivityIndicator, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { useMe } from '@/lib/auth/use-me';
import { useFormatInstant } from '@/lib/calendar/use-format-instant';
import { deviceKeys } from '@/lib/exams/device-keys';
import { isExamsOff } from '@/lib/exams/errors';
import { EXAM_ATTEMPT_LABEL, EXAM_STATE_LABEL, attemptEnded, examActions } from '@/lib/exams/model';
import { useExamCards } from '@/lib/exams/queries';
import type { ExamCard } from '@/lib/exams/types';
import { isOfflineError } from '@/lib/quizzes/errors';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { NeedsConnection } from './needs-connection';
import { ProblemBanner } from '../problem-banner';
import { Button, Card, EmptyState, Tag, Text } from '../ui';

import { AfterExam } from './after-exam';

const ICON = { ios: 'doc.text', android: 'assignment' } as const;
const STATE_TONE = { SCHEDULED: 'info', OPEN: 'success', CLOSED: 'neutral' } as const satisfies Record<ExamCard['state'], 'info' | 'success' | 'neutral'>;

export function openExam(schoolId: string, sittingId: string) {
  router.push({ pathname: '/exams/sitting/[sittingId]', params: { sittingId, schoolId } });
}

/**
 * The exams of one school as the API sends them: when, how long, whether a code is needed, where the student stands. Nothing of
 * a paper is here. An exam that is over no longer needs its device key: the list deletes any that is still stored.
 */
export function ExamCardList({ schoolId }: { schoolId: string }) {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const { query, cards } = useExamCards(schoolId);
  const swept = useRef(new Set<string>());
  const userId = useMe().data?.id;

  useEffect(() => {
    if (!userId) return;
    for (const card of cards) {
      if (!attemptEnded(card) || swept.current.has(card.sittingId)) continue;
      swept.current.add(card.sittingId);
      void deviceKeys.discard(userId, card.sittingId).catch(() => undefined);
    }
  }, [cards, userId]);

  if (query.isError && isExamsOff(query.error)) return <EmptyState icon={ICON} title={t('mobile.exams.title')} body={t('mobile.exams.off')} />;
  if (cards.length === 0) {
    if (query.isPending) return query.fetchStatus === 'paused' ? <NeedsConnection onRetry={() => void query.refetch()} /> : <ActivityIndicator color={colors.primary} />;
    if (query.isError) {
      return isOfflineError(query.error) ? (
        <NeedsConnection onRetry={() => void query.refetch()} />
      ) : (
        <ProblemBanner error={query.error} fallbackTitle={t('mobile.exams.loadFailed')} fallbackBody={t('mobile.quizzes.tryAgain')} onRetry={() => void query.refetch()} />
      );
    }
    return <EmptyState icon={ICON} title={t('mobile.exams.title')} body={t('mobile.exams.empty')} />;
  }

  return (
    <View style={{ gap: spacing[3] }}>
      {cards.map((card) => (
        <ExamCardView key={card.sittingId} schoolId={schoolId} card={card} />
      ))}
      {query.hasNextPage ? <Button fullWidth={false} variant="ghost" label={t('mobile.quizzes.more')} loading={query.isFetchingNextPage} onPress={() => void query.fetchNextPage()} /> : null}
    </View>
  );
}

function ExamCardView({ schoolId, card }: { schoolId: string; card: ExamCard }) {
  const t = useTranslations();
  const format = useFormatInstant(card.timeZone);
  const actions = examActions(card);
  return (
    <Card>
      <View style={{ flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between', gap: 8 }}>
        <Text variant="caption" numberOfLines={1} style={{ flex: 1 }}>
          {[t(EXAM_ATTEMPT_LABEL[card.attempt]), card.subjectName].filter(Boolean).join(' · ')}
        </Text>
        <Tag label={t(EXAM_STATE_LABEL[card.state])} tone={STATE_TONE[card.state]} />
      </View>
      <Text variant="heading">{card.title}</Text>
      <Text variant="caption">{t('mobile.exams.card.opens', { time: format(card.opensAt) })}</Text>
      <Text variant="caption">{t('mobile.exams.card.closes', { time: format(card.closesAt) })}</Text>
      <Text variant="caption">{t('mobile.exams.card.duration', { minutes: card.durationMinutes })}</Text>
      {card.accessCodeRequired ? <Text variant="caption">{t('mobile.exams.card.codeNeeded')}</Text> : null}
      {actions.open ? (
        <Button label={actions.resume ? t('mobile.exams.card.continue') : t('mobile.exams.card.start')} onPress={() => openExam(schoolId, card.sittingId)} />
      ) : (
        <Button variant="ghost" label={t('mobile.exams.card.details')} onPress={() => openExam(schoolId, card.sittingId)} />
      )}
      {actions.over ? <AfterExam schoolId={schoolId} card={card} /> : null}
    </Card>
  );
}
