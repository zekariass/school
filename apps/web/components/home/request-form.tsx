"use client";

import { useQuery, useQueryClient } from "@tanstack/react-query";
import { BabyIcon, HouseIcon, InfoIcon, PlusIcon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useState } from "react";
import { FormField } from "@/components/console/form-field";
import { LoadingRows } from "@/components/console/states";
import { LearnerChoice } from "@/components/lessons/confirm-view";
import { FormDialog } from "@/components/school/form-dialog";
import { ChoiceSelect } from "@/components/tutor-directory/choice-select";
import { useDirectoryCapabilities } from "@/components/tutor-directory/gate";
import { LearnerDialog } from "@/components/tutoring/learner-dialog";
import { useTutorMutation } from "@/components/tutors/shared";
import { Button } from "@/components/ui/button";
import { Textarea } from "@/components/ui/textarea";
import { Link, useRouter } from "@/i18n/navigation";
import { createHomeRequest, hk } from "@/lib/home/queries";
import {
  FAMILY_LIST_HREF,
  REQUIREMENTS_MAX,
  areaOptions,
  buildRequest,
  defaultArea,
  defaultLength,
  emptyDraft,
  hasRequestProblems,
  homeProblemOf,
  lengthsFor,
  requestHref,
  requestProblems,
  requirementsRemaining,
  type RequestContext,
  type RequestDraft,
  type RequestProblems,
} from "@/lib/home/rules";
import { localName } from "@/lib/tutor-directory/view";
import { LEARNERS_GC_MS, OWN_STALE_MS, fetchLearners, tgk } from "@/lib/tutoring/queries";
import { pricesByLength } from "@/lib/tutoring/services";
import type { Learner, ProfileService } from "@/lib/tutoring/types";
import { dayIn } from "@/lib/tutoring/week";
import { useHomeProblemText } from "./hooks";
import { PaymentNote } from "./payment-note";
import { TimeRowsField } from "./time-rows-field";

export interface RequestFieldsProps {
  draft: RequestDraft;
  onChange: (draft: RequestDraft) => void;
  learners: readonly Learner[] | undefined;
  learnersLoading: boolean;
  areas: readonly { value: string; label: string }[];
  lengths: readonly number[];
  /** The person's own zone: the times are typed on its wall clock. */
  zone: string;
  /** The civil date "today" in `zone` (the earliest day the date field offers). */
  today: string;
  minNoticeHours?: number | undefined;
  /** Set after a submit attempt that did not pass the form's own checks. */
  problems: RequestProblems | null;
  onAddChild: () => void;
}

/**
 * The fields of the request form without a dialog around them (so they can be rendered and tested on their own): the child, the
 * family's area (only the areas the tutor's home service covers), one to five preferred times typed on the person's own wall
 * clock with the zone named, and what the family needs (plain text). No address is asked here: it is given only after the tutor
 * accepts. No price is shown anywhere.
 */
export function RequestFields({ draft, onChange, learners, learnersLoading, areas, lengths, zone, today, minNoticeHours, problems, onAddChild }: RequestFieldsProps) {
  const t = useTranslations("home.form");
  const list = learners ?? [];
  const set = (patch: Partial<RequestDraft>) => onChange({ ...draft, ...patch });
  const remaining = requirementsRemaining(draft.requirements);

  return (
    <>
      <fieldset className="flex flex-col gap-2" data-testid="home-form-learner">
        <legend className="mb-1 text-sm font-medium">{t("child")}</legend>
        {learnersLoading ? <LoadingRows rows={2} /> : null}
        {!learnersLoading && list.length === 0 ? (
          <div role="status" className="flex flex-col items-start gap-3 rounded-2xl border border-dashed p-4" data-testid="home-form-no-learners">
            <span aria-hidden className="grid size-10 place-items-center rounded-xl bg-accent">
              <BabyIcon className="size-5 text-primary" />
            </span>
            <p className="text-sm text-muted-foreground">{t("noLearners")}</p>
          </div>
        ) : null}
        {list.map((learner) => (
          <LearnerChoice key={learner.id} learner={learner} name="home-learner" checked={learner.id === draft.learnerId} onChoose={() => set({ learnerId: learner.id ?? "" })} />
        ))}
        <Button type="button" variant="outline" className="min-h-11 self-start" onClick={onAddChild} data-testid="home-form-add-child">
          <PlusIcon aria-hidden />
          {t("addChild")}
        </Button>
        {problems?.learner ? (
          <p role="alert" className="text-sm font-medium text-destructive" data-testid="home-form-learner-required">
            {t("learnerRequired")}
          </p>
        ) : null}
      </fieldset>

      <FormField label={t("area")} hint={t("areaHint")} error={problems?.area ? t("areaRequired") : null}>
        {(props) => <ChoiceSelect {...props} value={draft.areaId} noneLabel={t("areaChoose")} options={areas} onChange={(value) => set({ areaId: value })} />}
      </FormField>

      <TimeRowsField
        legend={t("times")}
        hint={t("timesHint")}
        rows={draft.times}
        onChange={(times) => set({ times })}
        lengths={lengths}
        zone={zone}
        today={today}
        minNoticeHours={minNoticeHours}
        problems={problems?.rows}
        noTimes={problems?.noTimes}
        testId="home-form-times"
      />

      <FormField label={t("requirements")} hint={remaining < 0 ? undefined : t("requirementsHint", { max: REQUIREMENTS_MAX })} error={problems?.requirementsTooLong || remaining < 0 ? t("requirementsTooLong", { max: REQUIREMENTS_MAX }) : null}>
        {(props) => (
          <Textarea {...props} rows={3} value={draft.requirements} onChange={(event) => set({ requirements: event.target.value })} className="[field-sizing:fixed] [overflow-wrap:anywhere]" data-testid="home-form-requirements" />
        )}
      </FormField>
    </>
  );
}

/**
 * "Request a home lesson": the dialog of a tutor's profile. It sends one request (`POST /tutoring/home-requests`, with an
 * `Idempotency-Key` kept only while the same form is retried after a lost answer) and opens the request's page. What is typed
 * (the child, the area, the times, the words) lives in this dialog's state only and is gone when it closes. The API's refusal is
 * shown inline in its own words, a 404 as "not available" (it never says why), and "one request already open" with the way to it.
 */
export function RequestDialog({
  tutorId,
  service,
  zone,
  now: nowOverride,
  onClose,
}: {
  tutorId: string;
  service: ProfileService;
  /** The person's own zone (their place, D42). */
  zone: string;
  /** The form's clock (milliseconds); tests only. */
  now?: number;
  onClose: () => void;
}) {
  const t = useTranslations("home.form");
  const locale = useLocale();
  const router = useRouter();
  const client = useQueryClient();
  const problemText = useHomeProblemText();
  const capabilities = useDirectoryCapabilities();
  const learners = useQuery({ queryKey: tgk.learners, queryFn: fetchLearners, gcTime: LEARNERS_GC_MS, staleTime: OWN_STALE_MS, refetchOnWindowFocus: false, retry: false });
  const areas = areaOptions(service.areas, (name) => localName(name, locale));
  const lengths = lengthsFor(pricesByLength(service.prices).map((price) => price.durationMinutes), capabilities.data?.lessonDurations);
  const [now] = useState(() => nowOverride ?? Date.now());
  const [draft, setDraft] = useState<RequestDraft>(() => ({ ...emptyDraft(defaultLength(lengths)), areaId: defaultArea(areas) }));
  const [adding, setAdding] = useState(false);
  const [shown, setShown] = useState<RequestProblems | null>(null);
  const ctx: RequestContext = { tutorId, serviceId: service.id ?? "", zone, now, minNoticeHours: service.minNoticeHours, horizonDays: service.bookingHorizonDays };
  const list = learners.data?.items ?? [];
  // A single child is the obvious one, but a child is never chosen for the person when there are several.
  const learnerId = draft.learnerId && list.some((l) => l.id === draft.learnerId) ? draft.learnerId : list.length === 1 ? (list[0]?.id ?? "") : "";
  const effective: RequestDraft = { ...draft, learnerId };

  const send = useTutorMutation(
    (body: NonNullable<ReturnType<typeof buildRequest>>, key) => createHomeRequest(body, key),
    async (created) => {
      await client.invalidateQueries({ queryKey: hk.family });
      onClose();
      if (created.id) router.push(requestHref(created.id));
    },
  );
  const problem = send.isError ? homeProblemOf(send.error) : null;

  return (
    <>
      <FormDialog
        icon={HouseIcon}
        title={t("title")}
        description={t("description")}
        submitLabel={t("submit")}
        pending={send.isPending}
        error={send.isError ? problemText(send.error, t("failed")) : null}
        onClose={onClose}
        onSubmit={() => {
          // The clock is read again at the moment of sending: a form left open must not accept a time that has passed since.
          const sending: RequestContext = { ...ctx, now: nowOverride ?? Date.now() };
          const check = requestProblems(effective, sending);
          if (hasRequestProblems(check)) {
            setShown(check);
            return;
          }
          setShown(null);
          const body = buildRequest(effective, sending);
          if (body) send.mutate(body);
        }}
      >
        <PaymentNote />
        <p className="flex items-start gap-2 text-sm text-muted-foreground">
          <InfoIcon className="mt-0.5 size-4 shrink-0" aria-hidden />
          {t("addressLater")}
        </p>
        <RequestFields
          draft={effective}
          onChange={setDraft}
          learners={list}
          learnersLoading={learners.isPending}
          areas={areas}
          lengths={lengths}
          zone={zone}
          today={dayIn(now, zone)}
          minNoticeHours={service.minNoticeHours}
          problems={shown}
          onAddChild={() => setAdding(true)}
        />
        {problem === "exists" ? (
          <p className="text-sm">
            <Link href={FAMILY_LIST_HREF} className="font-semibold text-primary underline underline-offset-4" data-testid="home-form-exists-link">
              {t("existsLink")}
            </Link>
          </p>
        ) : null}
      </FormDialog>
      {adding ? <LearnerDialog onClose={() => setAdding(false)} /> : null}
    </>
  );
}
