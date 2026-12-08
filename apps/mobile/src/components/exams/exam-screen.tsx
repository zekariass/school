import { useQueryClient } from '@tanstack/react-query';
import { router, Stack } from 'expo-router';
import { useCallback, useEffect, useState } from 'react';
import { ActivityIndicator } from 'react-native';
import { useTranslations } from 'use-intl';

import { ProblemBanner } from '@/components/problem-banner';
import { NeedsConnection } from './needs-connection';
import { Button, EmptyState, Screen, Text } from '@/components/ui';
import { deviceKeys } from '@/lib/exams/device-keys';
import { isExamGone, isExamsOff } from '@/lib/exams/errors';
import { examCardsKey, examProbeKey } from '@/lib/exams/keys';
import { useExamCards } from '@/lib/exams/queries';
import { cardsKey as quizCardsKey } from '@/lib/quizzes/keys';
import { isOfflineError } from '@/lib/quizzes/errors';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { ExamIntro, type Started } from './exam-intro';
import { ExamRunner, type ExamEnd } from './exam-runner';

type Phase = { kind: 'intro' } | ({ kind: 'running' } & Started) | { kind: 'ended'; end: ExamEnd };

/**
 * One exam of the student: the introduction, the paper while it runs, and a closing note. The route carries ids only. The paper
 * (questions, answers, the device key in use) is state of this screen: when the phase changes or the screen is left it is
 * gone, and the device key is deleted from secure storage as soon as the attempt has ended.
 */
export function ExamScreen({ schoolId, sittingId }: { schoolId: string; sittingId: string }) {
  const t = useTranslations();
  const { colors } = useAppTheme();
  const queryClient = useQueryClient();
  const [phase, setPhase] = useState<Phase>({ kind: 'intro' });
  const { query, cards } = useExamCards(schoolId);
  const card = cards.find((candidate) => candidate.sittingId === sittingId);
  const { hasNextPage, isFetchingNextPage, fetchNextPage } = query;

  // The list is paged: look further until this exam is found (the list is bounded).
  useEffect(() => {
    if (!card && hasNextPage && !isFetchingNextPage) void fetchNextPage();
  }, [card, hasNextPage, isFetchingNextPage, fetchNextPage]);

  const refreshLists = useCallback(() => {
    void queryClient.invalidateQueries({ queryKey: examCardsKey(schoolId) });
    void queryClient.invalidateQueries({ queryKey: examProbeKey(schoolId) });
    void queryClient.invalidateQueries({ queryKey: quizCardsKey(schoolId) });
  }, [queryClient, schoolId]);

  const ended = useCallback(
    (end: ExamEnd) => {
      // However it ended, this phone has no more use for the device key; the paper leaves memory with the phase.
      void deviceKeys.discard(sittingId).catch(() => undefined);
      setPhase({ kind: 'ended', end });
      refreshLists();
    },
    [sittingId, refreshLists],
  );

  const running = phase.kind === 'running';
  const header = <Stack.Screen options={{ headerShown: !running, gestureEnabled: !running }} />;

  if (phase.kind === 'running') {
    return (
      <Screen edges={['top', 'bottom']} contentStyle={{ paddingHorizontal: 0, paddingVertical: 0, gap: 0 }}>
        {header}
        <ExamRunner
          key={sittingId}
          schoolId={schoolId}
          sittingId={sittingId}
          deviceKey={phase.deviceKey}
          session={phase.session}
          receivedAt={phase.receivedAt}
          accessCodeRequired={card?.accessCodeRequired ?? false}
          onEnded={ended}
        />
      </Screen>
    );
  }

  if (phase.kind === 'ended') {
    return (
      <Screen edges={['bottom']}>
        {header}
        <EmptyState
          icon={{ ios: 'checkmark.circle.fill', android: 'check_circle' }}
          title={phase.end.reason === 'submitted' ? t('mobile.exams.ended.submittedTitle') : t('mobile.exams.ended.closedTitle')}
          body={card?.title ?? ''}>
          {phase.end.reason === 'closed' ? <Text style={{ textAlign: 'center' }}>{t('mobile.exams.ended.closedBody')}</Text> : null}
          {phase.end.autoSubmitted ? <Text style={{ textAlign: 'center' }}>{t('family.quizzes.attempt.timeRanOut')}</Text> : null}
          <Text tone="muted" style={{ textAlign: 'center' }}>
            {t('family.quizzes.attempt.marksLater')}
          </Text>
          <Button label={t('mobile.exams.ended.back')} onPress={() => router.back()} />
        </EmptyState>
      </Screen>
    );
  }

  return (
    <Screen scroll edges={['bottom']}>
      {header}
      {card ? (
        <ExamIntro schoolId={schoolId} card={card} onStarted={(started) => setPhase({ kind: 'running', ...started })} onClosed={refreshLists} onRefresh={refreshLists} />
      ) : query.isError && (isExamGone(query.error) || isExamsOff(query.error)) ? (
        <EmptyState icon={{ ios: 'lock', android: 'lock' }} title={t('mobile.exams.gone.title')} body={t('mobile.exams.gone.body')}>
          <Button label={t('common.back')} onPress={() => router.back()} />
        </EmptyState>
      ) : query.isError && !isOfflineError(query.error) ? (
        <ProblemBanner error={query.error} fallbackTitle={t('mobile.exams.loadFailed')} fallbackBody={t('mobile.quizzes.tryAgain')} onRetry={() => void query.refetch()} />
      ) : query.isError || query.fetchStatus === 'paused' ? (
        <NeedsConnection onRetry={() => void query.refetch()} />
      ) : query.isPending || hasNextPage ? (
        <ActivityIndicator color={colors.primary} />
      ) : (
        <EmptyState icon={{ ios: 'lock', android: 'lock' }} title={t('mobile.exams.gone.title')} body={t('mobile.exams.gone.body')}>
          <Button label={t('common.back')} onPress={() => router.back()} />
        </EmptyState>
      )}
    </Screen>
  );
}
