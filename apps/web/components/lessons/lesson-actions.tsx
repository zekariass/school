"use client";

import { useMutation, useQueryClient } from "@tanstack/react-query";
import { EyeIcon, FlagIcon, VideoIcon, XCircleIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { useProblemText } from "@/components/tutors/shared";
import { Button } from "@/components/ui/button";
import { DocumentLink } from "@/components/document-link";
import { cancelBooking, cancelLesson, disputeBooking, lk } from "@/lib/lessons/queries";
import { DISPUTE_NOTE_MAX, canWatch, classroomLink, joinStateOf, type JoinState } from "@/lib/lessons/rules";
import { DISPUTE_REASONS, FAMILY_CANCEL_REASONS, TUTOR_CANCEL_REASONS, type BookingCapabilities, type BookingStatus, type CancelReason, type DisputeReason, type FamilyCancelReason, type TutorCancelReason } from "@/lib/lessons/types";
import { useWhen } from "./hooks";
import { LessonReasonDialog } from "./reason-dialog";

/** The few fields the buttons read: both the family's booking and the tutor's lesson have them. */
export interface LessonLike {
  id?: string;
  status?: BookingStatus;
  endsAt?: string;
  capabilities?: Pick<BookingCapabilities, "canJoin" | "joinOpensAt"> & Partial<BookingCapabilities>;
}

/**
 * "Join" (and, for the family, "Watch the lesson"): plain links (full document loads, so the classroom page gets its own CSP and
 * Permissions-Policy; a client-side navigation would keep the headers of this page) to the classroom page, which asks the API for the seat when the person
 * presses its own button there (the token is therefore never carried from one page to the next). On from the API's
 * `canJoin`, or once the clock has passed `joinOpensAt` (the API checks again at the join); before that it says when it opens.
 * "Watch the lesson" follows the API's own `canObserve` (the window, a learner who may still take part and a verified booking
 * adult), never the role.
 */
export function JoinControls({ lesson, role, now }: { lesson: LessonLike; role: "family" | "tutor"; now: number }) {
  const t = useTranslations("lessons.join");
  const when = useWhen();
  const state: JoinState = joinStateOf(lesson, now);
  const id = lesson.id ?? "";
  if (state === "closed") return null;
  return (
    <div className="flex flex-col gap-2" data-testid="join-controls" data-state={state}>
      <div className="flex flex-wrap gap-2">
        {state === "open" ? (
          <Button asChild className="min-h-12" data-testid="join-now">
            <DocumentLink href={classroomLink(id, role === "tutor" ? "tutor" : "family")}>
              <VideoIcon aria-hidden />
              {role === "tutor" ? t("hostNow") : t("joinNow")}
            </DocumentLink>
          </Button>
        ) : (
          <Button type="button" className="min-h-12" disabled data-testid="join-later">
            <VideoIcon aria-hidden />
            {role === "tutor" ? t("hostNow") : t("joinNow")}
          </Button>
        )}
        {role === "family" && canWatch(lesson, state) ? (
          <Button asChild variant="outline" className="min-h-12" data-testid="watch-now">
            <DocumentLink href={classroomLink(id, "watch")}>
              <EyeIcon aria-hidden />
              {t("watch")}
            </DocumentLink>
          </Button>
        ) : null}
      </div>
      {state === "later" && lesson.capabilities?.joinOpensAt ? <p className="text-sm text-muted-foreground">{t("opensAt", { when: `${when.clock(lesson.capabilities.joinOpensAt)} (${when.day(lesson.capabilities.joinOpensAt)})` })}</p> : null}
    </div>
  );
}

/**
 * Cancel a paid lesson. The family's button is offered for a paid lesson and the API answers its own refusal (409
 * `tutoring.cancel_window_passed`: free until `cancelFreeUntil`, 24 hours before by default) inside the dialog; a tutor cancels
 * a paid lesson at any time (`POST /tutoring/lessons/{id}/cancel`, a full refund to the family). Reason codes are the closed
 * list of each role; nothing is typed.
 */
export function CancelLesson({ id, role, freeUntil, onDone }: { id: string; role: "family" | "tutor"; freeUntil?: string | undefined; onDone?: () => void }) {
  const t = useTranslations("lessons.cancel");
  const tr = useTranslations("lessons.reasons.cancel");
  const problemText = useProblemText();
  const client = useQueryClient();
  const when = useWhen();
  const [open, setOpen] = useState(false);
  const cancel = useMutation({
    gcTime: 0,
    mutationFn: (reason: CancelReason) => (role === "tutor" ? cancelLesson(id, reason as TutorCancelReason) : cancelBooking(id, reason as FamilyCancelReason)),
    onSuccess: async () => {
      await Promise.all([client.invalidateQueries({ queryKey: lk.family }), client.invalidateQueries({ queryKey: lk.tutorRoot })]);
      setOpen(false);
      onDone?.();
    },
  });
  const codes = role === "tutor" ? TUTOR_CANCEL_REASONS : FAMILY_CANCEL_REASONS;
  return (
    <>
      <Button type="button" variant="outline" className="min-h-11" onClick={() => setOpen(true)} data-testid="cancel-lesson">
        <XCircleIcon aria-hidden />
        {t("button")}
      </Button>
      {open ? (
        <LessonReasonDialog
          title={t("title")}
          description={role === "tutor" ? t("tutorBody") : freeUntil ? t("familyBody", { until: `${when.day(freeUntil)}, ${when.clock(freeUntil)}` }) : t("familyBodyNoDate")}
          confirmLabel={t("confirm")}
          cancelLabel={t("keep")}
          reasonLabel={t("reason")}
          codes={codes as readonly CancelReason[]}
          codeText={(code) => tr(code)}
          pending={cancel.isPending}
          error={cancel.isError ? problemText(cancel.error, t("failed")) : null}
          onSubmit={(code) => cancel.mutate(code)}
          onClose={() => {
            cancel.reset();
            setOpen(false);
          }}
        />
      ) : null}
    </>
  );
}

/**
 * Dispute a completed lesson inside the window the API names (`disputeUntil`): a reason code and an optional note of at most
 * 1,000 characters that only platform operations read. The call is not idempotent (a repeat is 409), so a second press is
 * stopped while it runs, and the API's refusals are shown as they are.
 */
export function DisputeLesson({ id, until }: { id: string; until?: string | undefined }) {
  const t = useTranslations("lessons.dispute");
  const tr = useTranslations("lessons.reasons.dispute");
  const problemText = useProblemText();
  const client = useQueryClient();
  const when = useWhen();
  const [open, setOpen] = useState(false);
  const dispute = useMutation({
    gcTime: 0,
    mutationFn: (vars: { reasonCode: DisputeReason; note: string }) => disputeBooking(id, { reasonCode: vars.reasonCode, ...(vars.note ? { note: vars.note } : {}) }),
    onSuccess: async () => {
      await client.invalidateQueries({ queryKey: lk.family });
      setOpen(false);
    },
  });
  return (
    <>
      <Button type="button" variant="outline" className="min-h-11" onClick={() => setOpen(true)} data-testid="dispute-lesson">
        <FlagIcon aria-hidden />
        {t("button")}
      </Button>
      {open ? (
        <LessonReasonDialog
          title={t("title")}
          description={until ? t("body", { until: `${when.day(until)}, ${when.clock(until)}` }) : t("bodyNoDate")}
          confirmLabel={t("confirm")}
          reasonLabel={t("reason")}
          codes={DISPUTE_REASONS}
          codeText={(code) => tr(code)}
          noteMax={DISPUTE_NOTE_MAX}
          noteLabel={t("note")}
          pending={dispute.isPending}
          error={dispute.isError ? problemText(dispute.error, t("failed")) : null}
          onSubmit={(code, note) => dispute.mutate({ reasonCode: code, note })}
          onClose={() => {
            dispute.reset();
            setOpen(false);
          }}
        />
      ) : null}
    </>
  );
}
