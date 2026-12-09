"use client";

import { useMutation, useQueryClient } from "@tanstack/react-query";
import { CheckIcon, FilePenLineIcon, XIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useRef, useState } from "react";
import { toast } from "sonner";
import { useFormatInstant } from "@/components/calendar-preference";
import { FormField } from "@/components/console/form-field";
import { EmptyNotice, ErrorNotice, LoadingRows } from "@/components/console/states";
import { ConfirmDialog } from "@/components/school/confirm-dialog";
import { SelectField } from "@/components/school/fields";
import { FormDialog } from "@/components/school/form-dialog";
import { useSchool } from "@/components/school/school-context";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Textarea } from "@/components/ui/textarea";
import { errorMessage } from "@/lib/console/errors";
import { newIdempotencyKey } from "@/lib/console/idempotency";
import { formatScore } from "@/lib/grading/entry";
import { AMENDMENT_REASONS, amendmentBody, amendmentProblems, initialAmendment, MAX_NOTE, type AmendmentFormState, type AmendmentProblem } from "@/lib/grading/marklist";
import { planAssessments } from "@/lib/grading/plan";
import { decideAmendment, gk, requestAmendment } from "@/lib/grading/queries";
import type { Amendment, AmendmentReason, AmendmentTarget, Assessment, MarklistSheet } from "@/lib/grading/types";
import { SP } from "@/lib/school/access";
import { useAmendments, useGradebook } from "./use-grading";

type Decision = { amendment: Amendment; decision: "approve" | "reject" };

/**
 * The changes of a published marklist: a writer proposes one with a reason, somebody else with the right to approve decides.
 * The list is the API's; "request" follows `can.requestAmendment`, the decision buttons the person's approval right and never
 * their own proposal (the API refuses both again).
 */
export function Amendments({ schoolId, classId, sheet, assessments }: { schoolId: string; classId: string; sheet: MarklistSheet; assessments: readonly Assessment[] }) {
  const t = useTranslations("school.grading.amendments");
  const ts = useTranslations("school.grading.amendments.status");
  const tr = useTranslations("school.grading.amendments.reasons");
  const format = useFormatInstant();
  const { userId, permissions } = useSchool();
  const queryClient = useQueryClient();
  const { marklist } = sheet;
  const query = useAmendments(schoolId, classId, marklist.id);
  const [requesting, setRequesting] = useState(false);
  const [deciding, setDeciding] = useState<Decision | null>(null);
  const [error, setError] = useState<string | null>(null);

  const decide = useMutation({
    gcTime: 0,
    mutationFn: ({ amendment, decision }: Decision) => decideAmendment(schoolId, classId, marklist.id, amendment.id, decision),
    onSuccess: async (_, { decision }) => {
      toast.success(t(decision === "approve" ? "approved" : "rejected"));
      setDeciding(null);
      await queryClient.invalidateQueries({ queryKey: gk.classAll(schoolId, classId) });
    },
    onError: (e) => setError(errorMessage(e, t("failed"))),
  });

  const items = query.data ?? [];
  // Before anything is published there is nothing to amend; a proposal still waiting stays visible.
  if (!marklist.can.requestAmendment && marklist.status !== "PUBLISHED" && items.length === 0) return null;
  const approver = permissions.has(SP.gradingApprove);
  const nameOf = (id: string) => sheet.students.find((s) => s.studentId === id)?.displayName ?? t("formerStudent");
  const titleOf = (id: string | undefined) => assessments.find((a) => a.id === id)?.title ?? t("assessment");
  const ask = (next: Decision) => {
    setError(null);
    setDeciding(next);
  };

  return (
    <section aria-labelledby="amendments-title" className="flex flex-col gap-2" data-testid="amendments">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div>
          <h3 id="amendments-title" className="text-base font-bold">
            {t("title")}
          </h3>
          <p className="text-sm text-muted-foreground">{t("help")}</p>
        </div>
        {marklist.can.requestAmendment ? (
          <Button type="button" variant="outline" onClick={() => setRequesting(true)} data-testid="amendment-new">
            <FilePenLineIcon aria-hidden />
            {t("new")}
          </Button>
        ) : null}
      </div>
      {query.isPending ? (
        <LoadingRows rows={2} />
      ) : query.isError ? (
        <ErrorNotice message={errorMessage(query.error, t("loadFailed"))} onRetry={() => void query.refetch()} />
      ) : items.length === 0 ? (
        <EmptyNotice icon={FilePenLineIcon}>{t("empty")}</EmptyNotice>
      ) : (
        <ul className="flex flex-col gap-2">
          {items.map((a) => (
            <li key={a.id} className="flex flex-col gap-1 rounded-2xl border bg-card p-3 text-sm" data-testid="amendment">
              <div className="flex flex-wrap items-center gap-2">
                <Badge variant={a.status === "PENDING" ? "secondary" : "outline"}>{ts(a.status)}</Badge>
                <span className="font-semibold">{nameOf(a.studentId)}</span>
                <span className="text-muted-foreground">{a.target === "RESULT" ? titleOf(a.assessmentId) : t("periodScore")}</span>
              </div>
              <p className="tabular-nums">
                {a.oldScore === undefined || a.oldScore === null
                  ? t("proposed", { score: formatScore(a.newScore) })
                  : t("changed", { from: formatScore(a.oldScore), to: formatScore(a.newScore) })}
                {a.newLabel ? (
                  <>
                    {" "}
                    <Badge variant="secondary" className="ms-1">
                      {a.newLabel}
                    </Badge>
                  </>
                ) : null}
              </p>
              <p className="text-muted-foreground">{tr(a.reasonCode)}</p>
              {a.note ? <p className="whitespace-pre-wrap">{a.note}</p> : null}
              <p className="text-xs text-muted-foreground">{t("requestedAt", { when: format(a.requestedAt) })}</p>
              {a.status === "PENDING" && approver ? (
                a.requestedBy === userId ? (
                  <p className="text-muted-foreground">{t("ownRequest")}</p>
                ) : (
                  <span className="flex flex-wrap gap-2 pt-1">
                    <Button type="button" size="sm" onClick={() => ask({ amendment: a, decision: "approve" })} data-testid="amendment-approve">
                      <CheckIcon aria-hidden />
                      {t("approve")}
                    </Button>
                    <Button type="button" size="sm" variant="outline" onClick={() => ask({ amendment: a, decision: "reject" })} data-testid="amendment-reject">
                      <XIcon aria-hidden />
                      {t("reject")}
                    </Button>
                  </span>
                )
              ) : null}
            </li>
          ))}
        </ul>
      )}

      {requesting ? <AmendmentDialog schoolId={schoolId} classId={classId} sheet={sheet} assessments={assessments} onClose={() => setRequesting(false)} /> : null}
      {deciding ? (
        <ConfirmDialog
          title={t(deciding.decision === "approve" ? "confirmApprove.title" : "confirmReject.title")}
          description={t(deciding.decision === "approve" ? "confirmApprove.body" : "confirmReject.body")}
          confirmLabel={t(deciding.decision === "approve" ? "approve" : "reject")}
          destructive={deciding.decision === "reject"}
          pending={decide.isPending}
          error={error}
          onConfirm={() => {
            setError(null);
            decide.mutate(deciding);
          }}
          onClose={() => setDeciding(null)}
        />
      ) : null}
    </section>
  );
}

function AmendmentDialog({
  schoolId,
  classId,
  sheet,
  assessments,
  onClose,
}: {
  schoolId: string;
  classId: string;
  sheet: MarklistSheet;
  assessments: readonly Assessment[];
  onClose: () => void;
}) {
  const t = useTranslations("school.grading.amendments.form");
  const tr = useTranslations("school.grading.amendments.reasons");
  const queryClient = useQueryClient();
  const { marklist, plan } = sheet;
  const book = useGradebook(schoolId, classId, marklist.subjectId, marklist.academicPeriodId);
  const [state, setState] = useState<AmendmentFormState>(initialAmendment);
  const [showProblems, setShowProblems] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const key = useRef<{ fingerprint: string; key: string } | null>(null);
  const problems = amendmentProblems(state);
  const msg = (which: AmendmentProblem) => (showProblems && problems.includes(which) ? t(`problems.${which}`, { max: MAX_NOTE }) : null);
  const set = (patch: Partial<AmendmentFormState>) => setState((prev) => ({ ...prev, ...patch }));
  // The assessments of this plan (only those can be amended).
  const inPlan = planAssessments(plan, book.data?.assessments ?? [], assessments).filter((a) => a.componentId);

  const save = useMutation({
    gcTime: 0,
    mutationFn: () => {
      const body = amendmentBody(state);
      const fingerprint = JSON.stringify(body);
      if (!key.current || key.current.fingerprint !== fingerprint) key.current = { fingerprint, key: newIdempotencyKey() };
      return requestAmendment(schoolId, classId, marklist.id, body, key.current.key);
    },
    onSuccess: async () => {
      key.current = null;
      toast.success(t("sent"));
      await queryClient.invalidateQueries({ queryKey: gk.amendments(schoolId, classId, marklist.id) });
      onClose();
    },
    onError: (e) => setError(errorMessage(e, t("failed"))),
  });

  return (
    <FormDialog
      title={t("title")}
      description={t("help")}
      icon={FilePenLineIcon}
      submitLabel={t("submit")}
      pending={save.isPending}
      error={error}
      onSubmit={() => {
        setError(null);
        if (problems.length > 0) return setShowProblems(true);
        save.mutate();
      }}
      onClose={onClose}
    >
      <div className="flex flex-col gap-4" data-testid="amendment-form">
        <SelectField
          label={t("student")}
          value={state.studentId}
          onChange={(studentId) => set({ studentId })}
          options={sheet.students.map((s) => ({ value: s.studentId, label: s.displayName }))}
          placeholder={t("choose")}
          error={msg("student")}
        />
        <SelectField
          label={t("target")}
          value={state.target}
          onChange={(v) => set({ target: v as AmendmentTarget, assessmentId: "" })}
          options={[
            { value: "RESULT", label: t("targets.RESULT") },
            { value: "PERIOD_GRADE", label: t("targets.PERIOD_GRADE") },
          ]}
        />
        {state.target === "RESULT" ? (
          <SelectField
            label={t("assessment")}
            value={state.assessmentId}
            onChange={(assessmentId) => set({ assessmentId })}
            options={inPlan.map(({ assessment }) => ({ value: assessment.id, label: assessment.title }))}
            placeholder={t("choose")}
            error={msg("assessment")}
          />
        ) : null}
        <FormField label={t("score")} hint={t(state.target === "RESULT" ? "scoreHintResult" : "scoreHintPeriod")} error={msg("score")}>
          {(props) => <Input {...props} inputMode="decimal" value={state.newScore} onChange={(e) => set({ newScore: e.target.value })} data-testid="amendment-score" />}
        </FormField>
        <SelectField label={t("reason")} value={state.reasonCode} onChange={(v) => set({ reasonCode: v as AmendmentReason })} options={AMENDMENT_REASONS.map((value) => ({ value, label: tr(value) }))} />
        <FormField label={t("note")} hint={t("noteHint")} error={msg("note")}>
          {(props) => <Textarea {...props} rows={3} value={state.note} onChange={(e) => set({ note: e.target.value })} data-testid="amendment-note" />}
        </FormField>
      </div>
    </FormDialog>
  );
}
