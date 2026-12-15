import { useMutation, useQueryClient } from '@tanstack/react-query';
import { randomUUID } from 'expo-crypto';
import { router } from 'expo-router';
import { useRef, useState } from 'react';
import { ActivityIndicator, Pressable, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { useAnnounce } from '@/lib/a11y/use-announce';
import { ApiRequestError } from '@/lib/api-error';
import { holdAttemptAfter, holdAttemptFor, holdBody, type HoldAttempt } from '@/lib/lessons/hold';
import { bookingsRoot } from '@/lib/lessons/keys';
import { createBooking } from '@/lib/lessons/requests';
import { confirmStateAfter, defaultLearnerId, holdProblemOf, type BookingLink, type ConfirmState } from '@/lib/lessons/rules';
import { onlineServices } from '@/lib/home/services';
import { usePreferences } from '@/lib/preferences/preferences-provider';
import { localName } from '@/lib/tutor-directory/model';
import { useTutorProfile } from '@/lib/tutor-directory/queries';
import { TUTORING_ROOT } from '@/lib/tutoring/keys';
import { KIND_LABEL } from '@/lib/tutoring/labels';
import { serviceKind } from '@/lib/tutoring/lessons';
import { useLearners } from '@/lib/tutoring/queries';
import type { Learner } from '@/lib/tutoring/types';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { ProblemBanner } from '../problem-banner';
import { Failure, NeedsConnection } from '../tutor-directory/states';
import { LearnerSheet } from '../tutoring/learner-sheet';
import { Button, Card, Text } from '../ui';
import { useMoney } from '../fees/fee-ui';

import { FamilyNoticeSheet } from './family-notice-sheet';
import { useLessonTime } from './parts';

/**
 * The confirm screen: what is being booked (tutor, kind, day and time in the person's zone and calendar with the zone named,
 * length, price), who it is for (the adult's learners; none is chosen for the person when there are several; "Add a child" opens
 * the same form as My children) and the schedule with Change. Next holds the slot (`POST /tutoring/bookings`); the hold's
 * refusals are read from the API: the family notice opens its step, a taken slot sends the person back to the times, anything
 * else is shown in the API's own sentence (a 429 with the time to wait). A made hold goes to the lesson's page, where it is paid.
 * The `Idempotency-Key` is kept only while the same request is retried after an answer that never came.
 */
export function ConfirmView({ link }: { link: BookingLink }) {
  const t = useTranslations();
  const { locale } = usePreferences();
  const { colors, radii, spacing, minTouchTarget } = useAppTheme();
  const client = useQueryClient();
  const money = useMoney();
  const lessonTime = useLessonTime();
  const profile = useTutorProfile(link.tutorId);
  const learners = useLearners();
  const [chosen, setChosen] = useState<string | null>(null);
  const [adding, setAdding] = useState(false);
  const [step, setStep] = useState<ConfirmState>('form');
  const attempt = useRef<HoldAttempt | null>(null);

  const list = learners.data?.items ?? [];
  const learnerId = chosen ?? defaultLearnerId(list);
  // An online service only: a HOME service is asked for with a request, never held.
  const service = onlineServices(profile.data?.services).find((candidate) => candidate.id === link.serviceId);
  const price = service?.prices?.find((candidate) => candidate.durationMinutes === link.durationMinutes);

  const hold = useMutation({
    gcTime: 0,
    // A hold is sensitive: offline it fails at once and is never queued or replayed later.
    networkMode: 'always',
    mutationFn: async () => {
      const body = holdBody({ learnerId, tutorId: link.tutorId, serviceId: link.serviceId, startsAt: link.startsAt, durationMinutes: link.durationMinutes });
      const current = holdAttemptFor(attempt.current, body, randomUUID);
      attempt.current = current;
      try {
        const held = await createBooking(body, current.key);
        attempt.current = null;
        return held;
      } catch (error) {
        attempt.current = holdAttemptAfter(current, { ok: false, status: error instanceof ApiRequestError ? error.status : undefined, code: error instanceof ApiRequestError ? error.problem?.code : undefined });
        throw error;
      }
    },
    onSuccess: (held) => {
      setStep('held');
      void client.invalidateQueries({ queryKey: bookingsRoot });
      if (held.id) router.replace({ pathname: '/tutor-directory/lesson/[bookingId]', params: { bookingId: held.id } });
    },
    onError: (error) => {
      const next = confirmStateAfter({ ok: false, error });
      setStep(next);
      // A taken slot: the times shown are out of date.
      if (next === 'slotTaken') void client.invalidateQueries({ queryKey: [TUTORING_ROOT, 'slots'] });
    },
  });
  const problem = hold.isError ? holdProblemOf(hold.error) : null;
  const retryAfter = hold.error instanceof ApiRequestError && problem === 'rateLimited' ? hold.error.retryAfterSeconds : undefined;
  useAnnounce(hold.error instanceof ApiRequestError ? hold.error.problem?.detail : undefined);

  if (profile.isError || learners.isError) {
    const failed = profile.isError ? profile : learners;
    return <Failure error={failed.error} fallback={t('mobile.lessons.confirm.loadFailed')} onRetry={() => void failed.refetch()} />;
  }
  if (!profile.data || !learners.data) {
    return profile.fetchStatus === 'paused' || learners.fetchStatus === 'paused' ? <NeedsConnection onRetry={() => void profile.refetch()} /> : <ActivityIndicator color={colors.primary} />;
  }

  // The tutor's own zone (the profile's, M46b) is named when its clock differs from the person's at that moment.
  const time = lessonTime(link.startsAt, profile.data.timeZone);
  const kind = service ? t(KIND_LABEL[serviceKind(service)]) : '';
  const chosenLearner = list.find((learner) => learner.id === learnerId);
  const canNext = !!learnerId && !hold.isPending && step !== 'notice';

  return (
    <View style={{ gap: spacing[4] }}>
      <Card>
        <Text variant="caption">{t('mobile.lessons.confirm.lesson')}</Text>
        <Text variant="heading">{profile.data.displayName ?? t('mobile.lessons.confirm.tutorFallback')}</Text>
        {kind ? <Text>{kind}</Text> : null}
        <Text variant="label">{t('mobile.lessons.confirm.length', { minutes: link.durationMinutes })}</Text>
        {price?.priceMinor !== undefined && price.currencyCode ? <Text variant="label">{t('mobile.lessons.confirm.price', { amount: money(price.priceMinor, price.currencyCode) })}</Text> : null}
      </Card>

      <Card>
        <Text variant="heading">{t('mobile.lessons.confirm.schedule')}</Text>
        <Text variant="label">{time.when}</Text>
        <Text variant="caption">{time.zone}</Text>
        {time.tutorZone ? <Text variant="caption">{time.tutorZone}</Text> : null}
        <Button variant="ghost" fullWidth={false} label={t('mobile.lessons.confirm.change')} accessibilityLabel={t('mobile.lessons.confirm.changeLabel')} onPress={() => router.back()} />
      </Card>

      <View style={{ gap: spacing[2] }}>
        <Text variant="heading">{t('mobile.lessons.confirm.who')}</Text>
        {list.length === 0 ? <Text tone="muted">{t('mobile.lessons.confirm.noLearners')}</Text> : null}
        <View accessibilityRole="radiogroup" accessibilityLabel={t('mobile.lessons.confirm.who')} style={{ gap: spacing[2] }}>
          {list.map((learner) => (
            <LearnerChoice key={learner.id} learner={learner} selected={learner.id === learnerId} locale={locale} onPress={() => setChosen(learner.id ?? null)} minTouch={minTouchTarget} radius={radii.xl} />
          ))}
        </View>
        {chosenLearner?.minor === true ? <Text variant="caption">{t('mobile.lessons.confirm.minorNote')}</Text> : null}
        <Button variant="ghost" label={t('mobile.tutoring.children.add')} onPress={() => setAdding(true)} />
      </View>

      {hold.isError ? <HoldProblem problem={problem} error={hold.error} retryAfter={retryAfter} /> : null}
      {step === 'slotTaken' ? <Button variant="secondary" label={t('mobile.lessons.confirm.chooseAnother')} onPress={() => router.back()} /> : null}

      {!learnerId && list.length > 0 ? <Text variant="caption">{t('mobile.lessons.confirm.chooseLearner')}</Text> : null}
      <Button label={t('mobile.lessons.confirm.next')} disabled={!canNext || step === 'held'} loading={hold.isPending} onPress={() => hold.mutate()} />
      <Text variant="caption">{t('mobile.lessons.confirm.nextHint')}</Text>

      {adding ? <LearnerSheet learner={null} onClose={() => setAdding(false)} /> : null}
      {step === 'notice' ? (
        <FamilyNoticeSheet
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

export function LearnerChoice({ learner, selected, locale, onPress, minTouch, radius }: { learner: Learner; selected: boolean; locale: string; onPress: () => void; minTouch: number; radius: number }) {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const name = learner.kind === 'SELF' ? t('mobile.tutoring.children.you') : (learner.firstName ?? '');
  const grade = localName(learner.grade?.name, locale) || learner.gradeLabel || '';
  const detail = [learner.ageYears !== undefined ? t('mobile.tutoring.children.age', { age: learner.ageYears }) : null, grade ? t('mobile.tutoring.children.grade', { grade }) : null].filter(Boolean).join(' · ');
  return (
    <Pressable
      accessibilityRole="radio"
      accessibilityLabel={[name, detail].filter(Boolean).join(', ')}
      accessibilityState={{ selected }}
      onPress={onPress}
      style={{ minHeight: minTouch, flexDirection: 'row', alignItems: 'center', gap: spacing[3], padding: spacing[3], borderRadius: radius, borderWidth: 1, borderColor: selected ? colors.primary : colors.border, backgroundColor: selected ? colors.accent : colors.card }}>
      <View accessibilityElementsHidden importantForAccessibility="no-hide-descendants" style={{ width: 20, height: 20, borderRadius: 10, borderWidth: 2, borderColor: selected ? colors.primary : colors.mutedForeground, alignItems: 'center', justifyContent: 'center' }}>
        {selected ? <View style={{ width: 10, height: 10, borderRadius: 5, backgroundColor: colors.primary }} /> : null}
      </View>
      <View style={{ flex: 1 }}>
        <Text variant="label">{name}</Text>
        {detail ? <Text variant="caption">{detail}</Text> : null}
      </View>
    </Pressable>
  );
}

function HoldProblem({ problem, error, retryAfter }: { problem: ReturnType<typeof holdProblemOf> | null; error: unknown; retryAfter: number | undefined }) {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  return (
    <View style={{ gap: spacing[2] }}>
      <ProblemBanner error={error} fallbackTitle={t('mobile.lessons.confirm.holdFailed')} fallbackBody={t('mobile.tutorDirectory.tryAgain')} />
      {problem === 'slotTaken' ? <Text variant="caption">{t('mobile.lessons.confirm.slotTakenHint')}</Text> : null}
      {problem === 'rateLimited' && retryAfter !== undefined ? <Text variant="caption">{t('mobile.lessons.confirm.retryAfter', { seconds: retryAfter })}</Text> : null}
    </View>
  );
}
