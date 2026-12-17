import { useMutation, useQueryClient } from '@tanstack/react-query';
import { randomUUID } from 'expo-crypto';
import { router } from 'expo-router';
import { useRef, useState } from 'react';
import { ActivityIndicator, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { useAnnounce } from '@/lib/a11y/use-announce';
import { ApiRequestError } from '@/lib/api-error';
import { gk } from '@/lib/groups/keys';
import { useFirstUpcomingEnrolments, useGroupClass } from '@/lib/groups/queries';
import { holdEnrolment } from '@/lib/groups/requests';
import {
  defaultEligibleId,
  enrolStateAfter,
  enrolmentInSection,
  groupHoldProblemOf,
  holdBody,
  isGone,
  mayAddSelf,
  splitByAge,
  timeById,
  totalOf,
  ageKind,
  type EnrolState,
} from '@/lib/groups/rules';
import { holdAttemptAfter } from '@/lib/lessons/hold';
import { usePreferences } from '@/lib/preferences/preferences-provider';
import { attemptFor, type Attempt } from '@/lib/tutoring/attempt';
import { learnersKey } from '@/lib/tutoring/keys';
import { useLearners } from '@/lib/tutoring/queries';
import { createLearner } from '@/lib/tutoring/requests';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { useMoney } from '../fees/fee-ui';
import { LearnerChoice } from '../lessons/confirm-view';
import { FamilyNoticeSheet } from '../lessons/family-notice-sheet';
import { ProblemBanner } from '../problem-banner';
import { Failure, NeedsConnection, NothingHere } from '../tutor-directory/states';
import { LearnerSheet } from '../tutoring/learner-sheet';
import { Button, Card, Text } from '../ui';

import { TutorLine, useAgesText, useGroupTimes } from './parts';

/**
 * Confirm an enrolment: the class, **only the learners the class takes by age** (D64: a child in a children's class, an adult in an
 * adult one; the others are listed with why and never offered; "Add a child" or "Add myself" where nobody fits), the chosen weekly
 * time with Change, the number of classes and the total the API sent, and **Next**, which holds a place (`POST
 * /tutoring/group-enrolments`). The `Idempotency-Key` is kept only while the same body is retried after an answer that never came.
 * Refusals are read from the API: the family notice opens its step, a full, closed or vanished time sends the person back to the
 * times (read again), everything else is the API's own sentence (a 429 with the time to wait). The route holds the class id and the
 * time's id and nothing else.
 */
export function EnrolView({ classId, sectionId }: { classId: string; sectionId: string }) {
  const t = useTranslations();
  const { locale } = usePreferences();
  const { colors, radii, spacing, minTouchTarget } = useAppTheme();
  const client = useQueryClient();
  const money = useMoney();
  const times = useGroupTimes();
  const agesText = useAgesText();
  const group = useGroupClass(classId);
  const learners = useLearners();
  const [chosen, setChosen] = useState<string | null>(null);
  const [adding, setAdding] = useState(false);
  const [step, setStep] = useState<EnrolState>('form');
  const attempt = useRef<Attempt | null>(null);
  const selfAttempt = useRef<Attempt | null>(null);

  const list = learners.data?.items ?? [];
  const groups = group.data?.ageGroups;
  const { eligible, ineligible } = splitByAge(list, groups);
  const learnerId = chosen && eligible.some((learner) => learner.id === chosen) ? chosen : defaultEligibleId(eligible);
  const time = timeById(group.data?.weeklyTimes, sectionId);

  const hold = useMutation({
    gcTime: 0,
    // A hold is sensitive: offline it fails at once and is never queued or replayed later.
    networkMode: 'always',
    mutationFn: async () => {
      const body = holdBody({ learnerId, sectionId });
      const current = attemptFor(attempt.current, body, randomUUID);
      attempt.current = current;
      try {
        const held = await holdEnrolment(body, current.key);
        attempt.current = null;
        return held;
      } catch (error) {
        attempt.current = holdAttemptAfter(current, { ok: false, status: error instanceof ApiRequestError ? error.status : undefined, code: error instanceof ApiRequestError ? error.problem?.code : undefined });
        throw error;
      }
    },
    onSuccess: (held) => {
      setStep('held');
      void client.invalidateQueries({ queryKey: gk.enrolmentsRoot });
      void client.invalidateQueries({ queryKey: gk.probe });
      void client.invalidateQueries({ queryKey: gk.classOne(classId) });
      if (held.id) router.replace({ pathname: '/tutor-directory/group-enrolments/[enrolmentId]', params: { enrolmentId: held.id } });
    },
    onError: (error) => {
      const next = enrolStateAfter({ ok: false, error });
      setStep(next);
      // A full, closed or vanished time: the times shown are out of date.
      if (next === 'times') void client.invalidateQueries({ queryKey: gk.classOne(classId) });
    },
  });
  const problem = hold.isError ? groupHoldProblemOf(hold.error) : null;
  const retryAfter = hold.error instanceof ApiRequestError && problem === 'rateLimited' ? hold.error.retryAfterSeconds : undefined;
  useAnnounce(hold.error instanceof ApiRequestError ? hold.error.problem?.detail : undefined);

  // "Add myself" (an adult class, the adult is not a learner yet) creates the SELF learner; the API's refusal is shown as it is.
  const addSelf = useMutation({
    gcTime: 0,
    networkMode: 'always',
    mutationFn: async () => {
      const body = { kind: 'SELF' as const };
      const current = attemptFor(selfAttempt.current, body, randomUUID);
      selfAttempt.current = current;
      try {
        const created = await createLearner(body, current.key);
        selfAttempt.current = null;
        return created;
      } catch (error) {
        selfAttempt.current = holdAttemptAfter(current, { ok: false, status: error instanceof ApiRequestError ? error.status : undefined, code: error instanceof ApiRequestError ? error.problem?.code : undefined });
        throw error;
      }
    },
    onSuccess: (created) => {
      void client.invalidateQueries({ queryKey: learnersKey });
      if (created.id) setChosen(created.id);
    },
  });

  // A refused hold that says a place exists already: find it in the family's own upcoming list.
  const existing = useFirstUpcomingEnrolments(problem === 'alreadyEnrolled');
  const existingId = enrolmentInSection(existing.data?.items, sectionId);

  if (group.isError && isGone(group.error)) return <NothingHere />;
  if (group.isError || learners.isError) {
    const failed = group.isError ? group : learners;
    return <Failure error={failed.error} fallback={t('mobile.groups.enrol.loadFailed')} onRetry={() => void failed.refetch()} />;
  }
  if (!group.data || !learners.data) {
    return group.fetchStatus === 'paused' || learners.fetchStatus === 'paused' ? <NeedsConnection onRetry={() => void group.refetch()} /> : <ActivityIndicator color={colors.primary} />;
  }

  const title = group.data.title ?? '';
  const kind = ageKind(groups);
  const currency = time?.currencyCode ?? group.data.currencyCode;
  const total = time ? totalOf(time) : undefined;
  const chosenLearner = list.find((learner) => learner.id === learnerId);
  const gone = !time;
  const full = !!time && (time.seatsLeft ?? 0) <= 0;
  const blocked = gone || full || step === 'times';
  const canNext = !!learnerId && !hold.isPending && !blocked && step !== 'notice' && step !== 'held';

  return (
    <View style={{ gap: spacing[4] }}>
      <Card>
        <Text variant="caption">{t('mobile.groups.enrol.theClass')}</Text>
        <Text variant="heading">{title}</Text>
        <Text variant="caption">{agesText(groups)}</Text>
        {time?.pricePerSessionMinor !== undefined && currency ? <Text variant="label">{t('mobile.groups.card.perClass', { amount: money(time.pricePerSessionMinor, currency) })}</Text> : null}
        <TutorLine tutor={group.data.tutor} />
      </Card>

      <Card>
        <Text variant="heading">{t('mobile.groups.enrol.schedule')}</Text>
        {time ? (
          <>
            <Text variant="label">{`${times.weekday(time)}, ${times.clock(time.firstSessionAt)}`}</Text>
            <Text variant="caption">{times.yourZone(time.firstSessionAt)}</Text>
            {times.classZone(time) ? <Text variant="caption">{times.classZone(time)}</Text> : null}
            {time.firstSessionAt ? <Text>{t('mobile.groups.enrol.firstClass', { date: times.when(time.firstSessionAt) })}</Text> : null}
            {time.sessionCount !== undefined ? <Text>{t('mobile.groups.enrol.sessions', { count: time.sessionCount })}</Text> : null}
            {total !== undefined && currency ? <Text variant="label">{t('mobile.groups.enrol.total', { amount: money(total, currency) })}</Text> : null}
          </>
        ) : null}
        <Button variant="ghost" fullWidth={false} label={t('mobile.groups.enrol.change')} accessibilityLabel={t('mobile.groups.enrol.changeLabel')} onPress={() => router.back()} />
      </Card>

      {blocked ? (
        <View accessibilityRole="alert" style={{ gap: spacing[2] }}>
          <Text>{t(full || problem === 'sectionFull' ? 'mobile.groups.enrol.blocked.full' : 'mobile.groups.enrol.blocked.gone')}</Text>
          <Button variant="secondary" label={t('mobile.groups.enrol.chooseAnother')} onPress={() => router.back()} />
        </View>
      ) : null}

      <View style={{ gap: spacing[2] }}>
        <Text variant="heading">{t('mobile.groups.enrol.learner')}</Text>
        {eligible.length === 0 ? <Text tone="muted">{t(kind === 'adults' ? 'mobile.groups.enrol.noEligibleAdults' : 'mobile.groups.enrol.noEligibleChildren')}</Text> : null}
        <View accessibilityRole="radiogroup" accessibilityLabel={t('mobile.groups.enrol.learner')} style={{ gap: spacing[2] }}>
          {eligible.map((learner) => (
            <LearnerChoice key={learner.id} learner={learner} selected={learner.id === learnerId} locale={locale} onPress={() => setChosen(learner.id ?? null)} minTouch={minTouchTarget} radius={radii.xl} />
          ))}
        </View>
        {ineligible.map(({ learner, reason }) => (
          <Text key={learner.id} variant="caption" accessibilityLabel={t(`mobile.groups.enrol.mismatch.${reason}`, { name: learner.kind === 'SELF' ? t('mobile.tutoring.children.you') : (learner.firstName ?? '') })}>
            {t(`mobile.groups.enrol.mismatch.${reason}`, { name: learner.kind === 'SELF' ? t('mobile.tutoring.children.you') : (learner.firstName ?? '') })}
          </Text>
        ))}
        {chosenLearner?.minor === true ? <Text variant="caption">{t('mobile.groups.enrol.minorNote', { name: chosenLearner.firstName ?? '' })}</Text> : null}
        {kind === 'children' ? <Button variant="ghost" label={t('mobile.tutoring.children.add')} onPress={() => setAdding(true)} /> : null}
        {mayAddSelf(groups, list) ? <Button variant="ghost" label={t('mobile.groups.enrol.addSelf')} loading={addSelf.isPending} onPress={() => addSelf.mutate()} /> : null}
        {addSelf.isError ? <ProblemBanner error={addSelf.error} fallbackTitle={t('mobile.groups.enrol.addSelfFailed')} fallbackBody={t('mobile.tutorDirectory.tryAgain')} /> : null}
      </View>

      {hold.isError ? (
        <View style={{ gap: spacing[2] }}>
          <ProblemBanner error={hold.error} fallbackTitle={t('mobile.groups.enrol.holdFailed')} fallbackBody={t('mobile.tutorDirectory.tryAgain')} />
          {problem === 'rateLimited' && retryAfter !== undefined ? <Text variant="caption">{t('mobile.groups.enrol.retryAfter', { seconds: retryAfter })}</Text> : null}
          {problem === 'alreadyEnrolled' ? (
            <Button
              variant="secondary"
              label={t('mobile.groups.enrol.existing')}
              onPress={() => (existingId ? router.replace({ pathname: '/tutor-directory/group-enrolments/[enrolmentId]', params: { enrolmentId: existingId } }) : router.replace('/tutor-directory/group-enrolments'))}
            />
          ) : null}
        </View>
      ) : null}

      {!learnerId && eligible.length > 0 ? <Text variant="caption">{t('mobile.groups.enrol.chooseLearner')}</Text> : null}
      <Text variant="caption">{t('mobile.groups.enrol.paidInFull')}</Text>
      <Button label={t('mobile.groups.enrol.next')} disabled={!canNext} loading={hold.isPending} onPress={() => hold.mutate()} />
      <Text variant="caption">{t('mobile.groups.enrol.holdNote')}</Text>

      {adding ? <LearnerSheet learner={null} onClose={() => setAdding(false)} /> : null}
      {step === 'notice' ? (
        <FamilyNoticeSheet
          group
          onClose={() => setStep('form')}
          onAccepted={() => {
            setStep('form');
            hold.mutate();
          }}
        />
      ) : null}
    </View>
  );
}
