import { useQueryClient } from '@tanstack/react-query';
import { router, useLocalSearchParams } from 'expo-router';
import { useEffect, useState } from 'react';
import { ActivityIndicator } from 'react-native';
import { useTranslations } from 'use-intl';

import { ProblemBanner } from '@/components/problem-banner';
import { AttemptPaper } from '@/components/quizzes/attempt-paper';
import { NeedsConnection } from '@/components/quizzes/needs-connection';
import { Button, EmptyState, Screen, Text } from '@/components/ui';
import { useFormatInstant } from '@/lib/calendar/use-format-instant';
import { usePlaceOfSchool } from '@/lib/country/place';
import { useDataSaver } from '@/lib/data-saver/use-data-saver';
import { scaledInterval } from '@/lib/data-saver/rules';
import { isOfflineError, isQuizOff, isRefused } from '@/lib/quizzes/errors';
import { cardsKey } from '@/lib/quizzes/keys';
import { ENDING_POLL_MS } from '@/lib/quizzes/model';
import { usePaper } from '@/lib/quizzes/queries';
import { useAppTheme } from '@/lib/theme/theme-provider';

/**
 * One attempt of the student: the paper while the API says it is in progress, a closing note once it is handed in. The route
 * carries ids only.
 */
export default function Attempt() {
  const t = useTranslations();
  const { colors } = useAppTheme();
  const { attemptId, quizId, schoolId } = useLocalSearchParams<{ attemptId: string; quizId: string; schoolId: string }>();
  const dataSaver = useDataSaver();
  const [timeUp, setTimeUp] = useState(false);
  const query = usePaper(schoolId, quizId, attemptId, scaledInterval(timeUp ? ENDING_POLL_MS : false, dataSaver));
  // A refusal of the latest read (the attempt is no longer the student's to see) drops the paper from the screen.
  const refused = query.isError && (isRefused(query.error) || isQuizOff(query.error));
  const data = refused ? undefined : query.data;

  if (data?.attempt.status === 'IN_PROGRESS') {
    return (
      <Screen edges={['bottom']} contentStyle={{ paddingHorizontal: 0, paddingVertical: 0, gap: 0 }}>
        <AttemptPaper key={attemptId} schoolId={schoolId} quizId={quizId} attemptId={attemptId} attempt={data.attempt} receivedAt={data.receivedAt} onTimeUp={setTimeUp} />
      </Screen>
    );
  }

  return (
    <Screen edges={['bottom']}>
      {data ? (
        <HandedIn schoolId={schoolId} title={data.attempt.title} submittedAt={data.attempt.submittedAt} timeRanOut={data.attempt.autoSubmitted === true} />
      ) : refused ? (
        <EmptyState icon={{ ios: 'lock', android: 'lock' }} title={t('mobile.quizzes.gone.title')} body={t('mobile.quizzes.gone.body')}>
          <Button label={t('common.back')} onPress={() => router.back()} />
        </EmptyState>
      ) : query.isError && !isOfflineError(query.error) ? (
        <ProblemBanner error={query.error} fallbackTitle={t('family.quizzes.attempt.loadFailed')} fallbackBody={t('mobile.quizzes.tryAgain')} onRetry={() => void query.refetch()} />
      ) : query.isError || query.fetchStatus === 'paused' ? (
        <NeedsConnection onRetry={() => void query.refetch()} />
      ) : (
        <ActivityIndicator color={colors.primary} />
      )}
    </Screen>
  );
}

function HandedIn({ schoolId, title, submittedAt, timeRanOut }: { schoolId: string; title: string; submittedAt: string | undefined; timeRanOut: boolean }) {
  const t = useTranslations();
  const format = useFormatInstant(usePlaceOfSchool(schoolId)?.timeZone);
  const queryClient = useQueryClient();
  // However it ended (handed in, or the time ran out), the list of quizzes says something else now.
  useEffect(() => {
    void queryClient.invalidateQueries({ queryKey: cardsKey(schoolId) });
  }, [queryClient, schoolId]);
  return (
    <EmptyState icon={{ ios: 'checkmark.circle.fill', android: 'check_circle' }} title={t('family.quizzes.attempt.handedIn')} body={title}>
      {submittedAt ? <Text style={{ textAlign: 'center' }}>{t('family.quizzes.attempt.handedInAt', { time: format(submittedAt) })}</Text> : null}
      {timeRanOut ? <Text style={{ textAlign: 'center' }}>{t('family.quizzes.attempt.timeRanOut')}</Text> : null}
      <Text tone="muted" style={{ textAlign: 'center' }}>
        {t('family.quizzes.attempt.marksLater')}
      </Text>
      <Button label={t('family.quizzes.attempt.back')} onPress={() => router.back()} />
    </EmptyState>
  );
}
