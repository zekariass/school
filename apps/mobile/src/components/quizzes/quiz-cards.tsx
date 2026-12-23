import { useQueryClient } from '@tanstack/react-query';
import { randomUUID } from 'expo-crypto';
import { router } from 'expo-router';
import { useRef, useState } from 'react';
import { ActivityIndicator, Alert, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { useAnnounce } from '@/lib/a11y/use-announce';
import { problemOf } from '@/lib/api-error';
import { useFormatInstant } from '@/lib/calendar/use-format-instant';
import { usePlaceOfSchool } from '@/lib/country/place';
import { isOfflineError, isQuizOff } from '@/lib/quizzes/errors';
import { cardsKey } from '@/lib/quizzes/keys';
import { CARD_STATE_LABEL, cardActions } from '@/lib/quizzes/model';
import { useQuizCards } from '@/lib/quizzes/queries';
import { startAttempt } from '@/lib/quizzes/requests';
import type { QuizCard } from '@/lib/quizzes/types';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { ProblemBanner } from '../problem-banner';
import { Button, Card, EmptyState, Notice, Tag, Text } from '../ui';

import { NeedsConnection } from './needs-connection';

const ICON = { ios: 'questionmark.circle', android: 'quiz' } as const;

const STATE_TONE = { NOT_OPEN: 'neutral', OPEN: 'success', CLOSED: 'neutral' } as const satisfies Record<QuizCard['state'], 'neutral' | 'success'>;

function openAttempt(schoolId: string, quizId: string, attemptId: string) {
  router.push({ pathname: '/quizzes/attempt/[attemptId]', params: { attemptId, quizId, schoolId } });
}

/**
 * The quizzes of one school as the API sends them. Which buttons a card has comes from the card alone. Starting asks first; the
 * same `clientOpId` is sent while the same start is retried, so a lost answer never costs a second attempt.
 */
export function QuizCardList({ schoolId }: { schoolId: string }) {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const queryClient = useQueryClient();
  const { query, cards } = useQuizCards(schoolId);
  const [starting, setStarting] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const operations = useRef(new Map<string, string>());
  useAnnounce(error);

  async function start(quizId: string) {
    setStarting(quizId);
    setError(null);
    const clientOpId = operations.current.get(quizId) ?? randomUUID();
    operations.current.set(quizId, clientOpId);
    try {
      const attempt = await startAttempt(schoolId, quizId, clientOpId);
      operations.current.delete(quizId);
      openAttempt(schoolId, quizId, attempt.attemptId);
    } catch (failure) {
      setError(isOfflineError(failure) ? t('mobile.quizzes.offline.start') : (problemOf(failure)?.detail ?? t('family.quizzes.startFailed')));
    } finally {
      setStarting(null);
      void queryClient.invalidateQueries({ queryKey: cardsKey(schoolId) });
    }
  }

  function confirmStart(card: QuizCard) {
    const timed = card.timeLimitMinutes
      ? t('family.quizzes.startConfirm.timed', { minutes: card.timeLimitMinutes })
      : t('family.quizzes.startConfirm.untimed');
    const used = t('family.quizzes.attemptsUsed', { used: card.attemptsUsed, allowed: card.attemptsAllowed });
    Alert.alert(t('family.quizzes.startConfirm.title'), `${timed} ${used}`, [
      { text: t('common.cancel'), style: 'cancel' },
      { text: t('family.quizzes.startConfirm.confirm'), onPress: () => void start(card.quizId) },
    ]);
  }

  if (query.isError && isQuizOff(query.error)) return <EmptyState icon={ICON} title={t('family.quizzes.title')} body={t('family.quizzes.off')} />;
  if (cards.length === 0) {
    if (query.isPending) return query.fetchStatus === 'paused' ? <NeedsConnection onRetry={() => void query.refetch()} /> : <ActivityIndicator color={colors.primary} />;
    if (query.isError) {
      return isOfflineError(query.error) ? (
        <NeedsConnection onRetry={() => void query.refetch()} />
      ) : (
        <ProblemBanner error={query.error} fallbackTitle={t('family.quizzes.loadFailed')} fallbackBody={t('mobile.quizzes.tryAgain')} onRetry={() => void query.refetch()} />
      );
    }
    return <EmptyState icon={ICON} title={t('family.quizzes.title')} body={t('family.quizzes.empty')} />;
  }

  return (
    <View style={{ gap: spacing[3] }}>
      {error ? (
        <Notice tone="danger" accessibilityLiveRegion="polite">
          {error}
        </Notice>
      ) : null}
      {cards.map((card) => (
        <QuizCardView key={card.quizId} schoolId={schoolId} card={card} busy={starting === card.quizId} disabled={starting !== null} onStart={() => confirmStart(card)} />
      ))}
      {query.hasNextPage ? <Button fullWidth={false} variant="ghost" label={t('mobile.quizzes.more')} loading={query.isFetchingNextPage} onPress={() => void query.fetchNextPage()} /> : null}
    </View>
  );
}

function QuizCardView({ schoolId, card, busy, disabled, onStart }: { schoolId: string; card: QuizCard; busy: boolean; disabled: boolean; onStart: () => void }) {
  const t = useTranslations();
  const format = useFormatInstant(usePlaceOfSchool(schoolId)?.timeZone);
  const actions = cardActions(card);
  const { continueAttemptId } = actions;
  return (
    <Card>
      <View style={{ flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between', gap: 8 }}>
        <Text variant="caption" numberOfLines={1} style={{ flex: 1 }}>
          {card.subjectName ?? ''}
        </Text>
        <Tag label={t(CARD_STATE_LABEL[card.state])} tone={STATE_TONE[card.state]} />
      </View>
      <Text variant="heading">{card.title}</Text>
      {card.opensAt ? <Text variant="caption">{t('family.quizzes.opens', { time: format(card.opensAt) })}</Text> : null}
      {card.closesAt ? <Text variant="caption">{t('family.quizzes.closes', { time: format(card.closesAt) })}</Text> : null}
      <Text variant="caption">{card.timeLimitMinutes ? t('family.quizzes.timeLimit', { minutes: card.timeLimitMinutes }) : t('family.quizzes.noLimit')}</Text>
      <Text variant="caption">{t('family.quizzes.attemptsUsed', { used: card.attemptsUsed, allowed: card.attemptsAllowed })}</Text>
      {continueAttemptId ? <Button label={t('family.quizzes.continue')} onPress={() => openAttempt(schoolId, card.quizId, continueAttemptId)} /> : null}
      {actions.start ? <Button label={t('family.quizzes.start')} loading={busy} disabled={disabled} onPress={onStart} /> : null}
      {actions.review ? (
        <Button
          variant="ghost"
          label={t('family.quizzes.seeAnswers')}
          onPress={() => router.push({ pathname: '/quizzes/review/[quizId]', params: { quizId: card.quizId, schoolId } })}
        />
      ) : null}
      {actions.results ? <Button variant="ghost" label={t('family.quizzes.results')} onPress={() => router.push({ pathname: '/grading/results', params: { schoolId } })} /> : null}
    </Card>
  );
}
