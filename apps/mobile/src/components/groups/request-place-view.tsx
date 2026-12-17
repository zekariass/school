import { useMutation, useQueryClient } from '@tanstack/react-query';
import { randomUUID } from 'expo-crypto';
import { router } from 'expo-router';
import { useRef, useState } from 'react';
import { ActivityIndicator, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { useAnnounce } from '@/lib/a11y/use-announce';
import { ApiRequestError } from '@/lib/api-error';
import { gk } from '@/lib/groups/keys';
import { canRequest, placeBody, placeParams, placeProblemOf, requestStateAfter, type RequestState } from '@/lib/groups/places';
import { useFirstUpcomingPlaces, useGroupClass } from '@/lib/groups/queries';
import { requestPlace } from '@/lib/groups/requests';
import { ageKind, defaultEligibleId, isFullTime, isGone, mayAddSelf, splitByAge, timeById } from '@/lib/groups/rules';
import { holdAttemptAfter } from '@/lib/lessons/hold';
import { usePreferences } from '@/lib/preferences/preferences-provider';
import { attemptFor, type Attempt } from '@/lib/tutoring/attempt';
import { learnersKey } from '@/lib/tutoring/keys';
import { useLearners } from '@/lib/tutoring/queries';
import { createLearner } from '@/lib/tutoring/requests';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { LearnerChoice } from '../lessons/confirm-view';
import { ProblemBanner } from '../problem-banner';
import { Failure, NeedsConnection, NothingHere } from '../tutor-directory/states';
import { LearnerSheet } from '../tutoring/learner-sheet';
import { Button, Card, Text } from '../ui';

import { AreaLine, HomeNote, HomePriceLine } from './home-parts';
import { TutorLine, useAgesText, useGroupTimes } from './parts';

/**
 * Ask for a place in a weekly time of a class at a home (the same address as the enrolment of an online class: two ids and nothing
 * else). The class, its area (never the venue: the tutor shares it after accepting), **only the learners the class takes by age** (D64),
 * the chosen weekly time with Change, and **Send request**: `POST /tutoring/group-places`. **Nothing is paid or held**: there is no
 * notice, no payment step and no total. The `Idempotency-Key` is kept only while the same body is retried after an answer that never
 * came; the call is `networkMode: 'always'` (offline it fails at once and is never queued). Refusals are the API's own sentences; a full,
 * closed or vanished time sends the person back to the times (read again).
 */
export function RequestPlaceView({ classId, sectionId }: { classId: string; sectionId: string }) {
  const t = useTranslations();
  const { locale } = usePreferences();
  const { colors, radii, spacing, minTouchTarget } = useAppTheme();
  const client = useQueryClient();
  const times = useGroupTimes();
  const agesText = useAgesText();
  const group = useGroupClass(classId);
  const learners = useLearners();
  const [chosen, setChosen] = useState<string | null>(null);
  const [adding, setAdding] = useState(false);
  const [step, setStep] = useState<RequestState>('form');
  const attempt = useRef<Attempt | null>(null);
  const selfAttempt = useRef<Attempt | null>(null);

  const list = learners.data?.items ?? [];
  const groups = group.data?.ageGroups;
  const { eligible, ineligible } = splitByAge(list, groups);
  const learnerId = chosen && eligible.some((learner) => learner.id === chosen) ? chosen : defaultEligibleId(eligible);
  const time = timeById(group.data?.weeklyTimes, sectionId);

  const send = useMutation({
    gcTime: 0,
    // A request is sensitive: offline it fails at once and is never queued or replayed later.
    networkMode: 'always',
    mutationFn: async () => {
      const body = placeBody({ learnerId, sectionId });
      const current = attemptFor(attempt.current, body, randomUUID);
      attempt.current = current;
      try {
        const sent = await requestPlace(body, current.key);
        attempt.current = null;
        return sent;
      } catch (error) {
        attempt.current = holdAttemptAfter(current, { ok: false, status: error instanceof ApiRequestError ? error.status : undefined, code: error instanceof ApiRequestError ? error.problem?.code : undefined });
        throw error;
      }
    },
    onSuccess: (sent) => {
      setStep(requestStateAfter({ ok: true }));
      void client.invalidateQueries({ queryKey: gk.placesRoot });
      void client.invalidateQueries({ queryKey: gk.probe });
      void client.invalidateQueries({ queryKey: gk.classOne(classId) });
      if (sent.id) router.replace({ pathname: '/tutor-directory/group-places/[placeId]', params: placeParams(sent.id) });
    },
    onError: (error) => {
      const next = requestStateAfter({ ok: false, error });
      setStep(next);
      // A full, closed or vanished time: the times shown are out of date.
      if (next === 'times') void client.invalidateQueries({ queryKey: gk.classOne(classId) });
    },
  });
  const problem = send.isError ? placeProblemOf(send.error) : null;
  const retryAfter = send.error instanceof ApiRequestError && problem === 'rateLimited' ? send.error.retryAfterSeconds : undefined;
  useAnnounce(send.error instanceof ApiRequestError ? send.error.problem?.detail : undefined);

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

  // A refused request that says one exists already: find it in the family's own upcoming places.
  const existing = useFirstUpcomingPlaces(problem === 'alreadyRequested');
  const existingId = (existing.data?.items ?? []).find((place) => place.sectionId === sectionId && (place.status === 'REQUESTED' || place.status === 'ACCEPTED'))?.id;

  if (group.isError && isGone(group.error)) return <NothingHere />;
  if (group.isError || learners.isError) {
    const failed = group.isError ? group : learners;
    return <Failure error={failed.error} fallback={t('mobile.groups.home.request.loadFailed')} onRetry={() => void failed.refetch()} />;
  }
  if (!group.data || !learners.data) {
    return group.fetchStatus === 'paused' || learners.fetchStatus === 'paused' ? <NeedsConnection onRetry={() => void group.refetch()} /> : <ActivityIndicator color={colors.primary} />;
  }

  const title = group.data.title ?? '';
  const kind = ageKind(groups);
  const chosenLearner = list.find((learner) => learner.id === learnerId);
  const gone = !time;
  const full = !!time && isFullTime(time);
  const blocked = gone || full || step === 'times';
  const canSend = canRequest({ learnerId, timeOffered: !gone && step !== 'times', full, pending: send.isPending, sent: step === 'sent' });

  return (
    <View style={{ gap: spacing[4] }}>
      <Card>
        <Text variant="caption">{t('mobile.groups.home.request.theClass')}</Text>
        <Text variant="heading">{title}</Text>
        <Text variant="caption">{agesText(groups)}</Text>
        <AreaLine area={group.data.area} />
        <HomePriceLine priceMinor={time?.pricePerSessionMinor ?? group.data.pricePerSessionMinor} currency={time?.currencyCode ?? group.data.currencyCode} />
        <TutorLine tutor={group.data.tutor} />
      </Card>

      <Card>
        <Text variant="heading">{t('mobile.groups.home.request.schedule')}</Text>
        {time ? (
          <>
            <Text variant="label">{`${times.weekday(time)}, ${times.clock(time.firstSessionAt)}`}</Text>
            <Text variant="caption">{times.yourZone(time.firstSessionAt)}</Text>
            {times.classZone(time) ? <Text variant="caption">{times.classZone(time)}</Text> : null}
            {time.firstSessionAt ? <Text>{t('mobile.groups.home.request.firstClass', { date: times.when(time.firstSessionAt) })}</Text> : null}
            {time.sessionCount !== undefined ? <Text>{t('mobile.groups.home.request.sessions', { count: time.sessionCount })}</Text> : null}
          </>
        ) : null}
        <Button variant="ghost" fullWidth={false} label={t('mobile.groups.home.request.change')} accessibilityLabel={t('mobile.groups.home.request.changeLabel')} onPress={() => router.back()} />
      </Card>

      {blocked ? (
        <View accessibilityRole="alert" style={{ gap: spacing[2] }}>
          <Text>{t(full || problem === 'sectionFull' ? 'mobile.groups.home.request.blocked.full' : 'mobile.groups.home.request.blocked.gone')}</Text>
          <Button variant="secondary" label={t('mobile.groups.home.request.chooseAnother')} onPress={() => router.back()} />
        </View>
      ) : null}

      <View style={{ gap: spacing[2] }}>
        <Text variant="heading">{t('mobile.groups.home.request.learner')}</Text>
        {eligible.length === 0 ? <Text tone="muted">{t(kind === 'adults' ? 'mobile.groups.home.request.noEligibleAdults' : 'mobile.groups.home.request.noEligibleChildren')}</Text> : null}
        <View accessibilityRole="radiogroup" accessibilityLabel={t('mobile.groups.home.request.learner')} style={{ gap: spacing[2] }}>
          {eligible.map((learner) => (
            <LearnerChoice key={learner.id} learner={learner} selected={learner.id === learnerId} locale={locale} onPress={() => setChosen(learner.id ?? null)} minTouch={minTouchTarget} radius={radii.xl} />
          ))}
        </View>
        {ineligible.map(({ learner, reason }) => (
          <Text key={learner.id} variant="caption">
            {t(`mobile.groups.home.request.mismatch.${reason}`, { name: learner.kind === 'SELF' ? t('mobile.tutoring.children.you') : (learner.firstName ?? '') })}
          </Text>
        ))}
        {chosenLearner?.minor === true ? <Text variant="caption">{t('mobile.groups.home.request.minorNote', { name: chosenLearner.firstName ?? '' })}</Text> : null}
        {kind === 'children' ? <Button variant="ghost" label={t('mobile.tutoring.children.add')} onPress={() => setAdding(true)} /> : null}
        {mayAddSelf(groups, list) ? <Button variant="ghost" label={t('mobile.groups.home.request.addSelf')} loading={addSelf.isPending} onPress={() => addSelf.mutate()} /> : null}
        {addSelf.isError ? <ProblemBanner error={addSelf.error} fallbackTitle={t('mobile.groups.home.request.addSelfFailed')} fallbackBody={t('mobile.tutorDirectory.tryAgain')} /> : null}
      </View>

      <HomeNote />

      {send.isError ? (
        <View style={{ gap: spacing[2] }}>
          <ProblemBanner error={send.error} fallbackTitle={t('mobile.groups.home.request.sendFailed')} fallbackBody={t('mobile.tutorDirectory.tryAgain')} />
          {problem === 'rateLimited' && retryAfter !== undefined ? <Text variant="caption">{t('mobile.groups.home.request.retryAfter', { seconds: retryAfter })}</Text> : null}
          {problem === 'alreadyRequested' ? (
            <Button
              variant="secondary"
              label={t('mobile.groups.home.request.existing')}
              onPress={() => (existingId ? router.replace({ pathname: '/tutor-directory/group-places/[placeId]', params: placeParams(existingId) }) : router.replace('/tutor-directory/group-enrolments'))}
            />
          ) : null}
        </View>
      ) : null}

      {!learnerId && eligible.length > 0 ? <Text variant="caption">{t('mobile.groups.home.request.chooseLearner')}</Text> : null}
      <Button label={send.isPending ? t('mobile.groups.home.request.sending') : t('mobile.groups.home.request.send')} disabled={!canSend} loading={send.isPending} onPress={() => send.mutate()} />
      <Text variant="caption">{t('mobile.groups.home.request.sendNote')}</Text>

      {adding ? <LearnerSheet learner={null} onClose={() => setAdding(false)} /> : null}
    </View>
  );
}
