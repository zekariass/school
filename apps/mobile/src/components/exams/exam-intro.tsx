import { useEffect, useState } from 'react';
import { Alert, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { useAnnounce } from '@/lib/a11y/use-announce';
import { problemOf } from '@/lib/api-error';
import { useFormatInstant } from '@/lib/calendar/use-format-instant';
import { deviceKeys } from '@/lib/exams/device-keys';
import { isAccessCodeInvalid, isAttemptClosed, isUnconfirmed, retryAfterSeconds } from '@/lib/exams/errors';
import { EXAM_ATTEMPT_LABEL, EXAM_STATE_LABEL, examActions } from '@/lib/exams/model';
import { startExam } from '@/lib/exams/requests';
import type { ExamCard, ExamSession } from '@/lib/exams/types';

import { Button, Card, Notice, Tag, Text, TextField } from '../ui';

import { AfterExam } from './after-exam';

export interface Started {
  session: ExamSession;
  /** The monotonic clock when the answer arrived. */
  receivedAt: number;
  deviceKey: string;
}

/**
 * Before the exam: what it is, what the student should know, the access code, and the start. Starting asks first (the time
 * begins), makes (or finds) this phone's device key in secure storage and asks the API. The code stays in this component's
 * state and goes only in the request body.
 */
export function ExamIntro({
  schoolId,
  userId,
  card,
  onStarted,
  onClosed,
  onRefresh,
}: {
  schoolId: string;
  /** The signed-in account: the device key is kept per account and sitting. */
  userId: string | undefined;
  card: ExamCard;
  onStarted: (started: Started) => void;
  onClosed: () => void;
  onRefresh: () => void;
}) {
  const t = useTranslations();
  const format = useFormatInstant(card.timeZone);
  const actions = examActions(card);
  const [code, setCode] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [until, setUntil] = useState<number | null>(null);
  const [now, setNow] = useState(() => performance.now());
  useAnnounce(error);

  useEffect(() => {
    if (until === null) return;
    const timer = setInterval(() => setNow(performance.now()), 1000);
    return () => clearInterval(timer);
  }, [until]);
  const cooling = until !== null && now < until;
  const needsCode = card.accessCodeRequired && !actions.resume;

  async function start() {
    if (!userId) return;
    setBusy(true);
    setError(null);
    let deviceKey: string;
    try {
      deviceKey = await deviceKeys.forSitting(userId, card.sittingId);
    } catch {
      setError(t('mobile.exams.intro.keyFailed'));
      setBusy(false);
      return;
    }
    try {
      const session = await startExam(schoolId, card.sittingId, deviceKey, code.trim() || undefined);
      onStarted({ session, receivedAt: performance.now(), deviceKey });
    } catch (failure) {
      const wait = retryAfterSeconds(failure);
      if (isAttemptClosed(failure)) {
        void deviceKeys.discard(userId, card.sittingId).catch(() => undefined);
        onClosed();
      }
      // Without a definitive answer the exam may have started: say so, and look at the list again.
      if (isUnconfirmed(failure)) onRefresh();
      if (wait !== undefined) setUntil(performance.now() + wait * 1000);
      if (isAccessCodeInvalid(failure)) setCode('');
      setError(isUnconfirmed(failure) ? t('mobile.exams.intro.startUnconfirmed') : (problemOf(failure)?.detail ?? t('mobile.exams.intro.startFailed')));
    } finally {
      setBusy(false);
    }
  }

  function confirmStart() {
    if (actions.resume) {
      void start();
      return;
    }
    Alert.alert(t('mobile.exams.intro.confirmTitle'), t('mobile.exams.intro.confirmBody', { minutes: card.durationMinutes }), [
      { text: t('common.cancel'), style: 'cancel' },
      { text: t('mobile.exams.intro.confirm'), onPress: () => void start() },
    ]);
  }

  return (
    <View style={{ gap: 16 }}>
      <Card>
        <Text variant="caption">{[t(EXAM_ATTEMPT_LABEL[card.attempt]), card.subjectName].filter(Boolean).join(' · ')}</Text>
        <View style={{ flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between', gap: 8 }}>
          <Text variant="heading" style={{ flex: 1 }}>
            {card.title}
          </Text>
          <Tag label={t(EXAM_STATE_LABEL[card.state])} tone={card.state === 'OPEN' ? 'success' : card.state === 'SCHEDULED' ? 'info' : 'neutral'} />
        </View>
        <Text variant="caption">{t('mobile.exams.card.opens', { time: format(card.opensAt) })}</Text>
        <Text variant="caption">{t('mobile.exams.card.closes', { time: format(card.closesAt) })}</Text>
        <Text variant="caption">{t('mobile.exams.card.duration', { minutes: card.durationMinutes })}</Text>
      </Card>

      {actions.over ? (
        <Card>
          <Text>{t('mobile.exams.intro.over')}</Text>
          <AfterExam schoolId={schoolId} card={card} />
        </Card>
      ) : (
        <Card>
          <Text variant="heading">{t('mobile.exams.intro.knowTitle')}</Text>
          <Text>{t('mobile.exams.intro.keepOpen')}</Text>
          {card.singleDevice ? <Text>{t('mobile.exams.card.oneDevice')}</Text> : null}
          <Text>{t('mobile.exams.intro.privacy')}</Text>
        </Card>
      )}

      {card.state === 'SCHEDULED' ? (
        <>
          <Text tone="muted">{t('mobile.exams.intro.notOpen', { time: format(card.opensAt) })}</Text>
          <Button variant="ghost" label={t('mobile.exams.intro.refresh')} onPress={onRefresh} />
        </>
      ) : null}

      {actions.open ? (
        <>
          {card.accessCodeRequired ? (
            <TextField
              label={t('mobile.exams.intro.codeLabel')}
              hint={needsCode ? t('mobile.exams.intro.codeHint') : t('mobile.exams.intro.codeHintContinue')}
              value={code}
              onChangeText={setCode}
              autoCapitalize="characters"
              autoCorrect={false}
              spellCheck={false}
              autoComplete="off"
              importantForAutofill="no"
              maxLength={20}
              editable={!busy}
            />
          ) : null}
          {error ? (
            <Notice tone="danger" accessibilityLiveRegion="polite">
              {error}
            </Notice>
          ) : null}
          <Button
            label={actions.resume ? t('mobile.exams.card.continue') : t('mobile.exams.intro.start')}
            loading={busy}
            disabled={!userId || cooling || (needsCode && code.trim() === '')}
            onPress={confirmStart}
          />
        </>
      ) : error ? (
        <Notice tone="danger" accessibilityLiveRegion="polite">
          {error}
        </Notice>
      ) : null}
    </View>
  );
}
