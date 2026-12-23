import { useMutation, useQueryClient } from '@tanstack/react-query';
import { randomUUID } from 'expo-crypto';
import { useRef, useState } from 'react';
import { Pressable, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { DateStepper } from '@/components/absence/date-stepper';
import { useAnnounce } from '@/lib/a11y/use-announce';
import { ApiRequestError } from '@/lib/api-error';
import { addDays } from '@/lib/calendar/civil';
import { dateIn } from '@/lib/calendar/zone';
import { gk } from '@/lib/groups/keys';
import { holdAttemptAfter } from '@/lib/lessons/hold';
import { cancelSection, createSection, updateSection } from '@/lib/groups/requests';
import { SESSIONS_MAX, deadlineParts, draftOfSection, emptySection, movedDeadline, sectionProblems, toSectionCreate, type SectionDraft, type SectionProblem } from '@/lib/groups/rules';
import type { SectionMine } from '@/lib/groups/types';
import { QUARTER_MARKS } from '@/lib/home/rules';
import { TUTOR_CANCEL_REASONS, type TutorCancelReason } from '@/lib/lessons/types';
import { attemptFor, type Attempt } from '@/lib/tutoring/attempt';
import { zoneNote } from '@/lib/tutoring/week';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { useViewerZone } from '../lessons/parts';
import { useNow } from '../lessons/use-now';
import { ProblemBanner } from '../problem-banner';
import { ChoiceField } from '../tutor-directory/choice-field';
import { ChipSelect } from '../tutoring/chips';
import { Button, Sheet, Text, TextField } from '../ui';

const PROBLEM_LABEL = {
  timeRequired: 'mobile.groups.tutor.sectionForm.problem.timeRequired',
  timeInvalid: 'mobile.groups.tutor.sectionForm.problem.timeInvalid',
  datePast: 'mobile.groups.tutor.sectionForm.problem.datePast',
  countInvalid: 'mobile.groups.tutor.sectionForm.problem.countInvalid',
  deadlineIncomplete: 'mobile.groups.tutor.sectionForm.problem.deadlineIncomplete',
  deadlineInvalid: 'mobile.groups.tutor.sectionForm.problem.deadlineInvalid',
  deadlinePast: 'mobile.groups.tutor.sectionForm.problem.deadlinePast',
  deadlineAfterFirst: 'mobile.groups.tutor.sectionForm.problem.deadlineAfterFirst',
} as const satisfies Record<SectionProblem, string>;

const QUARTERS = QUARTER_MARKS.map((mark) => ({ value: mark, label: mark }));
const HORIZON_DAYS = 365;

/**
 * A weekly time of a class, created or (while it is a draft) changed: the date of the first class (its weekday is the weekly day), the
 * start time on the tutor's own wall clock (no native picker: it would speak the phone's zone), how many classes (1 to 52) and an
 * optional enrolment deadline (never after the first class). The zone is named and **sent explicitly**. A new time is a draft until
 * published from its page; a retry of the same unchanged form keeps its `Idempotency-Key`.
 */
export function SectionSheet({ classId, section, onClose, onSaved }: { classId: string; section: SectionMine | null; onClose: () => void; onSaved?: (sectionId: string | undefined) => void }) {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const client = useQueryClient();
  const viewerZone = useViewerZone();
  const zone = section?.timeZone ?? viewerZone;
  // The clock moves on while the sheet is open (a minute at a time is enough for a day and a deadline).
  const now = useNow(true, 60_000);
  const today = dateIn(now, zone);
  const [draft, setDraft] = useState<SectionDraft>(() => (section ? draftOfSection(section, zone, today) : emptySection(today)));
  const [tried, setTried] = useState(false);
  const [withDeadline, setWithDeadline] = useState(() => !!(section?.enrolmentDeadline));
  const attempt = useRef<Attempt | null>(null);
  const problems = sectionProblems(withDeadline ? draft : { ...draft, deadlineDate: '', deadlineTime: '' }, zone, today, now);

  const save = useMutation({
    gcTime: 0,
    networkMode: 'always',
    mutationFn: async () => {
      const body = toSectionCreate(withDeadline ? draft : { ...draft, deadlineDate: '', deadlineTime: '' }, zone);
      if (section?.id) return updateSection(section.id, body);
      const current = attemptFor(attempt.current, body, randomUUID);
      attempt.current = current;
      try {
        return await createSection(classId, body, current.key);
      } catch (error) {
        // The key stays only while it is not known whether the time was made (no answer, a 5xx); a refusal the server gave renews it.
        attempt.current = holdAttemptAfter(current, { ok: false, status: error instanceof ApiRequestError ? error.status : undefined, code: error instanceof ApiRequestError ? error.problem?.code : undefined });
        throw error;
      }
    },
    onSuccess: (saved) => {
      attempt.current = null;
      void client.invalidateQueries({ queryKey: gk.mine });
      if (section?.id) void client.invalidateQueries({ queryKey: gk.mySection(section.id) });
      onSaved?.(saved.id);
      onClose();
    },
  });
  useAnnounce(save.error instanceof ApiRequestError ? save.error.problem?.detail : undefined);
  const set = (patch: Partial<SectionDraft>) => {
    setDraft((current) => ({ ...current, ...patch }));
    save.reset();
  };
  const show = (...keys: SectionProblem[]) => {
    const found = keys.find((key) => problems.includes(key));
    return tried && found ? t(PROBLEM_LABEL[found]) : undefined;
  };
  const deadlineProblem = show('deadlineIncomplete', 'deadlineInvalid', 'deadlinePast', 'deadlineAfterFirst');

  function submit() {
    setTried(true);
    if (problems.length > 0) return;
    save.mutate();
  }

  return (
    <Sheet visible avoidKeyboard title={t(section ? 'mobile.groups.tutor.sectionForm.editTitle' : 'mobile.groups.tutor.sectionForm.addTitle')} onClose={onClose}>
      <Text variant="caption">{t('mobile.groups.tutor.sectionForm.zone', { zone: zoneNote(zone, now) })}</Text>
      <DateStepper label={t('mobile.groups.tutor.sectionForm.firstDate')} value={draft.firstSessionOn >= today ? draft.firstSessionOn : today} min={today} max={addDays(today, HORIZON_DAYS)} onChange={(firstSessionOn) => set({ firstSessionOn })} />
      <Text variant="caption">{t('mobile.groups.tutor.sectionForm.weekdayHint')}</Text>
      {show('datePast') ? (
        <Text variant="caption" tone="destructive" accessibilityRole="alert">
          {show('datePast')}
        </Text>
      ) : null}
      <ChoiceField label={t('mobile.groups.tutor.sectionForm.start')} noneLabel={t('mobile.groups.tutor.sectionForm.startChoose')} value={draft.startTime} options={QUARTERS} onChange={(startTime) => set({ startTime })} />
      {show('timeRequired', 'timeInvalid') ? (
        <Text variant="caption" tone="destructive" accessibilityRole="alert">
          {show('timeRequired', 'timeInvalid')}
        </Text>
      ) : null}
      <TextField label={t('mobile.groups.tutor.sectionForm.count')} hint={t('mobile.groups.tutor.sectionForm.countHint', { max: SESSIONS_MAX })} error={show('countInvalid')} value={draft.sessionCount} onChangeText={(sessionCount) => set({ sessionCount })} keyboardType="number-pad" />

      <Pressable
        accessibilityRole="switch"
        accessibilityLabel={t('mobile.groups.tutor.sectionForm.deadlineSwitch')}
        accessibilityState={{ checked: withDeadline }}
        onPress={() => {
          setWithDeadline(!withDeadline);
          if (!withDeadline && !draft.deadlineDate) set({ deadlineDate: today });
        }}
        style={{ minHeight: 44, justifyContent: 'center' }}>
        <Text variant="label">{withDeadline ? t('mobile.groups.tutor.sectionForm.deadlineOn') : t('mobile.groups.tutor.sectionForm.deadlineOff')}</Text>
      </Pressable>
      {withDeadline ? (
        <View style={{ gap: spacing[2] }}>
          <DateStepper label={t('mobile.groups.tutor.sectionForm.deadlineDate')} value={draft.deadlineDate || today} min={today} max={addDays(today, HORIZON_DAYS)} onChange={(deadlineDate) => set({ deadlineDate })} />
          <ChoiceField label={t('mobile.groups.tutor.sectionForm.deadlineTime')} noneLabel={t('mobile.groups.tutor.sectionForm.startChoose')} value={draft.deadlineTime} options={QUARTERS} onChange={(deadlineTime) => set({ deadlineTime })} />
          {deadlineProblem ? (
            <Text variant="caption" tone="destructive" accessibilityRole="alert">
              {deadlineProblem}
            </Text>
          ) : (
            <Text variant="caption">{t('mobile.groups.tutor.sectionForm.deadlineHint')}</Text>
          )}
        </View>
      ) : (
        <Text variant="caption">{t('mobile.groups.tutor.sectionForm.deadlineDefault')}</Text>
      )}

      {save.isError ? <ProblemBanner error={save.error} fallbackTitle={t('mobile.groups.tutor.sectionForm.saveFailed')} fallbackBody={t('mobile.tutorDirectory.tryAgain')} /> : null}
      <Button label={t(section ? 'mobile.groups.tutor.form.saveChanges' : 'mobile.groups.tutor.sectionForm.add')} loading={save.isPending} onPress={submit} />
      <Button variant="secondary" label={t('common.cancel')} onPress={onClose} />
    </Sheet>
  );
}

/** Move the enrolment deadline **once** to a later time (the API allows it once, before it passed, and never after the first class). */
export function MoveDeadlineSheet({ section, onClose }: { section: SectionMine; onClose: () => void }) {
  const t = useTranslations();
  const client = useQueryClient();
  const viewerZone = useViewerZone();
  const zone = section.timeZone ?? viewerZone;
  const now = useNow(true, 60_000);
  const today = dateIn(now, zone);
  const start = deadlineParts(section.enrolmentDeadline, zone);
  const [date, setDate] = useState(start.date || today);
  const [time, setTime] = useState(start.time);
  const instant = movedDeadline(date, time, zone);
  const move = useMutation({
    gcTime: 0,
    networkMode: 'always',
    mutationFn: () => updateSection(section.id!, { enrolmentDeadline: instant! }),
    onSuccess: (saved) => {
      client.setQueryData(gk.mySection(section.id!), saved);
      void client.invalidateQueries({ queryKey: gk.mine });
      onClose();
    },
  });
  useAnnounce(move.error instanceof ApiRequestError ? move.error.problem?.detail : undefined);
  return (
    <Sheet visible title={t('mobile.groups.tutor.deadline.title')} onClose={onClose}>
      <Text>{t('mobile.groups.tutor.deadline.body')}</Text>
      <Text variant="caption">{t('mobile.groups.tutor.sectionForm.zone', { zone: zoneNote(zone, now) })}</Text>
      <DateStepper label={t('mobile.groups.tutor.sectionForm.deadlineDate')} value={date} min={today} max={addDays(today, HORIZON_DAYS)} onChange={setDate} />
      <ChoiceField label={t('mobile.groups.tutor.sectionForm.deadlineTime')} noneLabel={t('mobile.groups.tutor.sectionForm.startChoose')} value={time} options={QUARTERS} onChange={setTime} />
      {move.isError ? <ProblemBanner error={move.error} fallbackTitle={t('mobile.groups.tutor.deadline.failed')} fallbackBody={t('mobile.tutorDirectory.tryAgain')} /> : null}
      <Button label={t('mobile.groups.tutor.deadline.confirm')} disabled={!instant} loading={move.isPending} onPress={() => move.mutate()} />
      <Button variant="secondary" label={t('common.cancel')} onPress={onClose} />
    </Sheet>
  );
}

/** The tutor cancels a weekly time with a reason from their list: every paid class that has not started is refunded and it counts on the tutor's record, which the sheet says. */
export function CancelSectionSheet({ section, onClose }: { section: SectionMine; onClose: () => void }) {
  // A weekly time of a class at a home: no money was paid, so the words say who is told and that the places end, nothing about refunds.
  const home = section.deliveryMode === 'HOME';
  const t = useTranslations();
  const client = useQueryClient();
  const [reason, setReason] = useState<TutorCancelReason | null>(null);
  const cancel = useMutation({
    gcTime: 0,
    networkMode: 'always',
    mutationFn: () => cancelSection(section.id!, reason!),
    onSuccess: (saved) => {
      client.setQueryData(gk.mySection(section.id!), saved);
      void client.invalidateQueries({ queryKey: gk.mine });
      onClose();
    },
  });
  useAnnounce(cancel.error instanceof ApiRequestError ? cancel.error.problem?.detail : undefined);
  return (
    <Sheet visible title={t('mobile.groups.tutor.cancelSection.title')} onClose={onClose}>
      <Text>{t(home ? 'mobile.groups.home.tutor.cancelSectionBody' : 'mobile.groups.tutor.cancelSection.body')}</Text>
      <ChipSelect
        accessibilityLabel={t('mobile.groups.cancel.reason')}
        options={TUTOR_CANCEL_REASONS.map((code) => ({ value: code, label: t(`mobile.lessons.reasons.${code}`) }))}
        selected={reason ? [reason] : []}
        onChange={([next]) => setReason(next ?? null)}
      />
      {cancel.isError ? <ProblemBanner error={cancel.error} fallbackTitle={t('mobile.groups.tutor.cancelSection.failed')} fallbackBody={t('mobile.tutorDirectory.tryAgain')} /> : null}
      <Button variant="destructive" label={t('mobile.groups.tutor.cancelSection.confirm')} disabled={!reason} loading={cancel.isPending} onPress={() => cancel.mutate()} />
      <Button variant="secondary" label={t('mobile.groups.cancel.keep')} onPress={onClose} />
    </Sheet>
  );
}
