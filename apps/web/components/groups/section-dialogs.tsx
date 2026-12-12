"use client";

import { useQueryClient } from "@tanstack/react-query";
import { CalendarClockIcon, CalendarPlusIcon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useState } from "react";
import { useFormatDate } from "@/components/calendar-preference";
import { FormField } from "@/components/console/form-field";
import { LessonReasonDialog } from "@/components/lessons/reason-dialog";
import { FormDialog } from "@/components/school/form-dialog";
import { useProblemText, useTutorMutation } from "@/components/tutors/shared";
import { Input } from "@/components/ui/input";
import { useDisplayPlace } from "@/components/display-context";
import { createSection, gk, cancelSection, updateSection } from "@/lib/groups/queries";
import { EMPTY_SECTION, SESSIONS_MAX, deadlineParts, isoDayOfDate, movedDeadline, sectionProblems, toSectionCreate, type SectionDraft, type SectionProblem } from "@/lib/groups/rules";
import { GROUP_TUTOR_CANCEL_REASONS, type SectionMine, type SectionUpdate, type TutorCancelReason } from "@/lib/groups/types";
import { dayName } from "@/lib/tutor-directory/view";
import { dayIn } from "@/lib/tutoring/week";

/** The zone a tutor types weekly times in: their own place's (D42); the browser's only before the place is known. Sent explicitly. */
export function useTutorZone(): string {
  return useDisplayPlace()?.timeZone ?? Intl.DateTimeFormat().resolvedOptions().timeZone;
}

type Vars = { create: ReturnType<typeof toSectionCreate> } | { update: SectionUpdate };

/**
 * Add or change a weekly time of a class (a DRAFT time only): the date of the first session (its weekday is the weekly day), the
 * start time, the number of sessions and, optionally, the last moment to enrol (default: a day before the first session; never
 * after it). Typed on the tutor's own wall clock with the zone named, and sent with an explicit zone. A new time keeps its
 * `Idempotency-Key` only while the same form is retried after a lost answer. `today` and `now` are the form's clock (tests).
 */
export function SectionFormDialog({ classId, mine, today: todayOverride, now: nowOverride, onClose }: { classId: string; mine?: SectionMine; today?: string; now?: number; onClose: () => void }) {
  const t = useTranslations("groupClasses.tutor.sectionForm");
  const locale = useLocale();
  const formatDate = useFormatDate();
  const problemText = useProblemText();
  const queryClient = useQueryClient();
  const zone = useTutorZone();
  const [clock] = useState(() => ({ now: nowOverride ?? Date.now() }));
  const today = todayOverride ?? dayIn(clock.now, zone);
  const [draft, setDraft] = useState<SectionDraft>(() => (mine ? draftOfSection(mine) : EMPTY_SECTION));
  const [submitted, setSubmitted] = useState(false);
  const problems = sectionProblems(draft, zone, today, clock.now);
  const set = (patch: Partial<SectionDraft>) => setDraft((current) => ({ ...current, ...patch }));
  const has = (problem: SectionProblem) => submitted && problems.includes(problem);
  const weekday = isoDayOfDate(draft.firstSessionOn);

  const save = useTutorMutation(
    async (vars: Vars, key) => ("create" in vars ? createSection(classId, vars.create, key) : updateSection(mine?.id ?? "", vars.update)),
    async () => {
      await queryClient.invalidateQueries({ queryKey: gk.mine });
      onClose();
    },
  );

  return (
    <FormDialog
      title={mine ? t("editTitle") : t("addTitle")}
      description={t("hint")}
      icon={CalendarPlusIcon}
      submitLabel={mine ? t("saveChanges") : t("add")}
      pending={save.isPending}
      error={save.isError ? problemText(save.error, t("saveFailed")) : null}
      onClose={onClose}
      onSubmit={() => {
        setSubmitted(true);
        if (problems.length > 0) return;
        const create = toSectionCreate(draft, zone);
        if (mine) {
          const { dayOfWeek, startTime, firstSessionOn, sessionCount, timeZone, enrolmentDeadline } = create;
          save.mutate({ update: { dayOfWeek, startTime, firstSessionOn, sessionCount, timeZone, ...(enrolmentDeadline ? { enrolmentDeadline } : {}) } });
        } else save.mutate({ create });
      }}
    >
      <p className="text-sm text-muted-foreground" data-testid="section-zone">
        {t("zone", { zone })}
      </p>
      <FormField label={t("firstDate")} hint={[weekday ? t("weekly", { day: dayName(weekday, locale) }) : t("firstDateHint"), draft.firstSessionOn ? formatDate(draft.firstSessionOn) : null].filter(Boolean).join(" · ")} error={has("dateRequired") ? t("problem.dateRequired") : has("datePast") ? t("problem.datePast") : null}>
        {(props) => <Input {...props} type="date" min={today} value={draft.firstSessionOn} onChange={(e) => set({ firstSessionOn: e.target.value })} />}
      </FormField>
      <FormField label={t("startTime")} error={has("timeRequired") ? t("problem.timeRequired") : null}>
        {(props) => <Input {...props} type="time" value={draft.startTime} onChange={(e) => set({ startTime: e.target.value })} />}
      </FormField>
      <FormField label={t("sessionCount")} hint={t("sessionCountHint", { max: SESSIONS_MAX })} error={has("countInvalid") ? t("problem.countInvalid", { max: SESSIONS_MAX }) : null}>
        {(props) => <Input {...props} inputMode="numeric" value={draft.sessionCount} onChange={(e) => set({ sessionCount: e.target.value })} />}
      </FormField>
      <fieldset className="flex flex-col gap-2">
        <legend className="text-sm font-medium">{t("deadline")}</legend>
        <div className="grid gap-3 sm:grid-cols-2">
          <FormField label={t("deadlineDate")} {...(draft.deadlineDate ? { hint: formatDate(draft.deadlineDate) } : {})}>{(props) => <Input {...props} type="date" value={draft.deadlineDate} onChange={(e) => set({ deadlineDate: e.target.value })} />}</FormField>
          <FormField label={t("deadlineTime")}>{(props) => <Input {...props} type="time" value={draft.deadlineTime} onChange={(e) => set({ deadlineTime: e.target.value })} />}</FormField>
        </div>
        <p className="text-sm text-muted-foreground">{t("deadlineHint")}</p>
        {has("deadlineIncomplete") ? <Problem text={t("problem.deadlineIncomplete")} /> : null}
        {has("deadlineInvalid") ? <Problem text={t("problem.deadlineInvalid")} /> : null}
        {has("deadlinePast") ? <Problem text={t("problem.deadlinePast")} /> : null}
        {has("deadlineAfterFirst") ? <Problem text={t("problem.deadlineAfterFirst")} /> : null}
      </fieldset>
    </FormDialog>
  );
}

function Problem({ text }: { text: string }) {
  return (
    <p role="alert" className="text-sm font-medium text-destructive">
      {text}
    </p>
  );
}

/** A draft time as the form shows it. The deadline starts empty: left empty it stays as it is (the API keeps what is not sent). */
function draftOfSection(section: SectionMine): SectionDraft {
  return {
    firstSessionOn: section.firstSessionOn ?? "",
    startTime: (section.startTime ?? "").slice(0, 5),
    sessionCount: section.sessionCount !== undefined ? String(section.sessionCount) : "",
    deadlineDate: "",
    deadlineTime: "",
  };
}

/**
 * Move the enrolment deadline of a published time **once**, to a later moment before the first session (the API says whether it can
 * still be moved: `deadlineMovable`, and refuses with 409 `tutoring.group_deadline_not_movable` or 422 `tutoring.group_deadline_invalid`
 * in its own words, shown here).
 */
export function MoveDeadlineDialog({ section, now: nowOverride, onClose }: { section: SectionMine; now?: number; onClose: () => void }) {
  const t = useTranslations("groupClasses.tutor.deadline");
  const formatDate = useFormatDate();
  const problemText = useProblemText();
  const queryClient = useQueryClient();
  const zone = useTutorZone();
  const [clock] = useState(() => nowOverride ?? Date.now());
  const initial = deadlineParts(section.enrolmentDeadline, section.timeZone ?? zone);
  const [date, setDate] = useState(initial.date);
  const [time, setTime] = useState(initial.time);
  const [submitted, setSubmitted] = useState(false);
  const instant = movedDeadline(date, time, section.timeZone ?? zone);
  const current = section.enrolmentDeadline ? Date.parse(section.enrolmentDeadline) : Number.NaN;
  const first = section.firstSessionOn && section.startTime ? movedDeadline(section.firstSessionOn, section.startTime.slice(0, 5), section.timeZone ?? zone) : null;
  const problem: "invalid" | "notLater" | "afterFirst" | null = !instant ? "invalid" : Date.parse(instant) <= current || Date.parse(instant) <= clock ? "notLater" : first && Date.parse(instant) > Date.parse(first) ? "afterFirst" : null;
  const move = useTutorMutation(
    async (vars: { enrolmentDeadline: string }) => updateSection(section.id ?? "", vars),
    async () => {
      await queryClient.invalidateQueries({ queryKey: gk.mine });
      await queryClient.invalidateQueries({ queryKey: gk.mySection(section.id ?? "") });
      onClose();
    },
  );
  return (
    <FormDialog
      title={t("title")}
      description={t("hint")}
      icon={CalendarClockIcon}
      submitLabel={t("confirm")}
      pending={move.isPending}
      error={move.isError ? problemText(move.error, t("failed")) : null}
      onClose={onClose}
      onSubmit={() => {
        setSubmitted(true);
        if (!problem && instant) move.mutate({ enrolmentDeadline: instant });
      }}
    >
      <p className="text-sm text-muted-foreground">{t("zone", { zone: section.timeZone ?? zone })}</p>
      <div className="grid gap-3 sm:grid-cols-2">
        <FormField label={t("date")} {...(date ? { hint: formatDate(date) } : {})} error={submitted && problem ? t(`problem.${problem}`) : null}>{(props) => <Input {...props} type="date" value={date} onChange={(e) => setDate(e.target.value)} />}</FormField>
        <FormField label={t("time")}>{(props) => <Input {...props} type="time" value={time} onChange={(e) => setTime(e.target.value)} />}</FormField>
      </div>
    </FormDialog>
  );
}

/**
 * Cancel a weekly time with a reason from the tutor's closed list. Every paid session that has not started is refunded to the
 * families in full and the cancellation is counted on the tutor's record, which the dialog says; the API's refusals are shown inside.
 */
export function CancelSectionDialog({ sectionId, onClose }: { sectionId: string; onClose: () => void }) {
  const t = useTranslations("groupClasses.tutor.cancelSection");
  const tr = useTranslations("lessons.reasons.cancel");
  const problemText = useProblemText();
  const queryClient = useQueryClient();
  const cancel = useTutorMutation(
    async (reason: TutorCancelReason) => cancelSection(sectionId, reason),
    async () => {
      await queryClient.invalidateQueries({ queryKey: gk.root });
      onClose();
    },
  );
  return (
    <LessonReasonDialog
      title={t("title")}
      description={t("body")}
      confirmLabel={t("confirm")}
      reasonLabel={t("reason")}
      codes={GROUP_TUTOR_CANCEL_REASONS}
      codeText={(code) => tr(code)}
      pending={cancel.isPending}
      error={cancel.isError ? problemText(cancel.error, t("failed")) : null}
      onSubmit={(code) => cancel.mutate(code)}
      onClose={() => {
        cancel.reset();
        onClose();
      }}
    />
  );
}
