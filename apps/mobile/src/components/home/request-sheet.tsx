import { useMutation, useQueryClient } from '@tanstack/react-query';
import { randomUUID } from 'expo-crypto';
import { router } from 'expo-router';
import { useRef, useState } from 'react';
import { ActivityIndicator, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { ApiRequestError } from '@/lib/api-error';
import { dayIn, zoneNote as zoneName } from '@/lib/tutoring/week';
import { requestAttemptAfter, requestAttemptFor, type RequestAttempt } from '@/lib/home/attempt';
import { hk } from '@/lib/home/keys';
import { createHomeRequest } from '@/lib/home/requests';
import {
  REQUIREMENTS_MAX,
  areaOptions,
  buildRequest,
  dayRange,
  defaultArea,
  defaultLength,
  emptyDraft,
  hasRequestProblems,
  homeProblemOf,
  lengthsFor,
  requestProblems,
  requirementsRemaining,
  withOfferedLength,
  type RequestContext,
  type RequestDraft,
  type RequestProblems,
} from '@/lib/home/rules';
import { usePreferences } from '@/lib/preferences/preferences-provider';
import { localName } from '@/lib/tutor-directory/model';
import { useDirectoryCapabilities } from '@/lib/tutor-directory/queries';
import type { ProfileService } from '@/lib/tutor-directory/types';
import { pricesByLength } from '@/lib/tutoring/lessons';
import { useLearners } from '@/lib/tutoring/queries';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { LearnerChoice } from '../lessons/confirm-view';
import { useViewerZone } from '../lessons/parts';
import { ChoiceField } from '../tutor-directory/choice-field';
import { LearnerSheet } from '../tutoring/learner-sheet';
import { Button, Sheet, Text, TextField } from '../ui';

import { InlineProblem, PaymentNote, useHomeProblemText } from './parts';
import { TimeRowsField } from './time-rows-field';

/**
 * "Request a home lesson": the sheet of a tutor's profile. It sends one request (`POST /tutoring/home-requests`, with an
 * `Idempotency-Key` kept only while the same form is retried after a lost answer) and opens the request's screen. What is chosen
 * (the child, the area, the times, the words) lives in this sheet's state only and is gone when it closes. The API's refusal is
 * shown inline in its own words, a 404 as "not available" (it never says why), and "one request already open" with the way to it.
 * The clock is read again at the moment of sending, so a form left open cannot send a time that has passed. No address is asked
 * here (it is given only after the tutor accepts) and no price is shown anywhere.
 */
export function HomeRequestSheet({ tutorId, service, onClose }: { tutorId: string; service: ProfileService; onClose: () => void }) {
  const t = useTranslations();
  const { locale } = usePreferences();
  const { colors, spacing } = useAppTheme();
  const client = useQueryClient();
  const zone = useViewerZone();
  const problemText = useHomeProblemText();
  const capabilities = useDirectoryCapabilities();
  const learners = useLearners();
  const areas = areaOptions(service.areas, (name) => localName(name, locale));
  const lengths = lengthsFor(pricesByLength(service.prices).map((price) => price.durationMinutes), capabilities.data?.lessonDurations);
  const [now] = useState(() => Date.now());
  const today = dayIn(now, zone);
  const range = dayRange(today, service.minNoticeHours, service.bookingHorizonDays);
  const [draft, setDraft] = useState<RequestDraft>(() => ({ ...emptyDraft(range.first, defaultLength(lengths)), areaId: defaultArea(areas) }));
  const [adding, setAdding] = useState(false);
  const [shown, setShown] = useState<RequestProblems | null>(null);
  const attempt = useRef<RequestAttempt | null>(null);
  const list = learners.data?.items ?? [];
  // A single child is the obvious one, but a child is never chosen for the person when there are several.
  const learnerId = draft.learnerId && list.some((learner) => learner.id === draft.learnerId) ? draft.learnerId : list.length === 1 ? (list[0]?.id ?? '') : '';
  const effective: RequestDraft = { ...draft, learnerId, times: draft.times.map((row) => withOfferedLength(row, lengths)) };
  const context = (at: number): RequestContext => ({ tutorId, serviceId: service.id ?? '', zone, now: at, minNoticeHours: service.minNoticeHours, horizonDays: service.bookingHorizonDays });
  const remaining = requirementsRemaining(draft.requirements);

  const send = useMutation({
    gcTime: 0,
    // Offline it fails at once and says so, instead of being paused with the family's words and replayed (or persisted) later.
    networkMode: 'always',
    mutationFn: async (body: NonNullable<ReturnType<typeof buildRequest>>) => {
      const current = requestAttemptFor(attempt.current, body, randomUUID);
      attempt.current = current;
      try {
        const created = await createHomeRequest(body, current.key);
        attempt.current = null;
        return created;
      } catch (error) {
        attempt.current = requestAttemptAfter(current, { ok: false, status: error instanceof ApiRequestError ? error.status : undefined, code: error instanceof ApiRequestError ? error.problem?.code : undefined });
        throw error;
      }
    },
    onSuccess: async (created) => {
      await client.invalidateQueries({ queryKey: hk.family });
      onClose();
      if (created.id) router.push({ pathname: '/tutor-directory/home-requests/[requestId]', params: { requestId: created.id } });
    },
  });
  const problem = send.isError ? homeProblemOf(send.error) : null;
  const failure = send.isError ? problemText(send.error, t('mobile.home.form.failed')) : null;

  const submit = () => {
    // The clock is read again at the moment of sending: a form left open must not accept a time that has passed since.
    const sending = context(Date.now());
    const check = requestProblems(effective, sending);
    if (hasRequestProblems(check)) {
      setShown(check);
      return;
    }
    setShown(null);
    const body = buildRequest(effective, sending);
    if (body) send.mutate(body);
  };

  return (
    <>
      <Sheet visible title={t('mobile.home.form.title')} avoidKeyboard onClose={onClose}>
        <Text>{t('mobile.home.form.description')}</Text>
        <PaymentNote />
        <Text variant="caption">{t('mobile.home.form.addressLater')}</Text>

        <View accessibilityRole="radiogroup" accessibilityLabel={t('mobile.home.form.child')} style={{ gap: spacing[2] }}>
          <Text variant="heading">{t('mobile.home.form.child')}</Text>
          {learners.isPending ? <ActivityIndicator color={colors.primary} /> : null}
          {!learners.isPending && list.length === 0 ? <Text tone="muted">{t('mobile.home.form.noLearners')}</Text> : null}
          {list.map((learner) => (
            <LearnerChoice key={learner.id} learner={learner} selected={learner.id === learnerId} locale={locale} onPress={() => setDraft({ ...draft, learnerId: learner.id ?? '' })} minTouch={44} radius={16} />
          ))}
          <Button variant="ghost" label={t('mobile.tutoring.children.add')} onPress={() => setAdding(true)} />
          {shown?.learner ? (
            <Text variant="caption" tone="destructive" accessibilityRole="alert">
              {t('mobile.home.form.learnerRequired')}
            </Text>
          ) : null}
        </View>

        <View style={{ gap: spacing[1] }}>
          <ChoiceField label={t('mobile.home.form.area')} noneLabel={t('mobile.home.form.areaChoose')} value={draft.areaId} options={areas} onChange={(areaId) => setDraft({ ...draft, areaId })} />
          <Text variant="caption">{t('mobile.home.form.areaHint')}</Text>
          {shown?.area ? (
            <Text variant="caption" tone="destructive" accessibilityRole="alert">
              {t('mobile.home.form.areaRequired')}
            </Text>
          ) : null}
        </View>

        <TimeRowsField
          legend={t('mobile.home.form.times')}
          hint={t('mobile.home.form.timesHint')}
          rows={effective.times}
          onChange={(times) => setDraft({ ...draft, times })}
          lengths={lengths}
          zoneNote={t('mobile.home.times.yourZone', { zone: zoneName(zone, now) })}
          firstDay={range.first}
          lastDay={range.last}
          minNoticeHours={service.minNoticeHours}
          problems={shown?.rows}
          noTimes={shown?.noTimes}
        />

        <TextField
          label={t('mobile.home.form.requirements')}
          hint={remaining < 0 ? undefined : t('mobile.home.form.requirementsHint', { max: REQUIREMENTS_MAX })}
          value={draft.requirements}
          onChangeText={(requirements) => setDraft({ ...draft, requirements })}
          multiline
          style={{ minHeight: 96, textAlignVertical: 'top', paddingTop: spacing[2] }}
          error={shown?.requirementsTooLong || remaining < 0 ? t('mobile.home.form.requirementsTooLong', { max: REQUIREMENTS_MAX }) : undefined}
        />

        {failure ? <InlineProblem error={send.error} fallback={t('mobile.home.form.failed')} /> : null}
        {problem === 'exists' ? (
          <Button
            variant="ghost"
            label={t('mobile.home.form.existsLink')}
            onPress={() => {
              onClose();
              router.push('/tutor-directory/home-requests');
            }}
          />
        ) : null}
        <Button label={t('mobile.home.form.submit')} loading={send.isPending} disabled={send.isPending} onPress={submit} />
        <Button variant="secondary" label={t('common.cancel')} onPress={onClose} />
        {/* Inside the sheet's own modal: a second modal opened beside one that is up cannot be presented on iOS. */}
        {adding ? <LearnerSheet learner={null} onClose={() => setAdding(false)} /> : null}
      </Sheet>
    </>
  );
}
