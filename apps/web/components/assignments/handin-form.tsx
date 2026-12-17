"use client";

import { useMutation, useQueryClient } from "@tanstack/react-query";
import { Loader2Icon, SendIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useRef, useState } from "react";
import { toast } from "sonner";
import { FormField } from "@/components/console/form-field";
import { Button } from "@/components/ui/button";
import { Textarea } from "@/components/ui/textarea";
import { ApiRequestError } from "@/lib/api-error";
import { errorMessage } from "@/lib/console/errors";
import { newIdempotencyKey } from "@/lib/console/idempotency";
import { createOpTracker, fileFieldKind, handInFromDraft, handInProblems, isStaleGroupWork, pinDraft, type HandInForm, type HandInIntent, type HandInProblem } from "@/lib/assignments/handin";
import { ak, editSubmission, handInSubmission, startSubmission } from "@/lib/assignments/queries";
import type { Assignment, Submission } from "@/lib/assignments/types";
import { MAX_FILES, MAX_SUBMISSION_TEXT, acceptsFiles, acceptsText, submissionMimeTypes } from "@/lib/assignments/view";
import { FileField } from "./file-field";

/**
 * The hand-in: write, add photos or PDFs, save a draft or hand it in. Starting an attempt carries one `clientOpId` per user
 * action (kept while the same action is retried after a failure, renewed after it worked) and no `Idempotency-Key`; an open
 * draft is edited and handed in through its own id. For a child, a guardian's id for the child is sent (`studentId`), a student
 * sends none. What was typed and the files stay when the API refuses (its sentence is shown). The text lives in this
 * component's memory and in the API, never in storage or a URL.
 *
 * A group's work is shared: the edit names the version the person started from (never a newer one that arrived in the
 * background), and when a teammate changed it the person is told and chooses to load their version.
 */
export function HandInEditor({
  schoolId,
  assignment,
  studentId,
  forChild,
  draft,
  groupId,
}: {
  schoolId: string;
  assignment: Assignment;
  studentId: string;
  /** A guardian handing in for the child (the request names the child). */
  forChild: boolean;
  /** The attempt that is still a draft, when there is one. */
  draft?: Submission;
  /** The person's group, in group work. */
  groupId?: string;
}) {
  const t = useTranslations("school.assignments.handIn");
  const tp = useTranslations("school.assignments.problems");
  const queryClient = useQueryClient();
  const [form, setForm] = useState<HandInForm>(() => handInFromDraft(draft));
  const [base, setBase] = useState(() => pinDraft(draft));
  const [error, setError] = useState<string | null>(null);
  const [stale, setStale] = useState(false);
  const [tried, setTried] = useState<"draft" | "submit" | null>(null);
  const tracker = useRef(createOpTracker(newIdempotencyKey));
  const types = assignment.submissionTypes;
  const fileKind = fileFieldKind(types);
  const group = !!assignment.groupWork;
  // Someone else of the group wrote since this form was filled.
  const changedElsewhere = group && !!draft && (draft.id !== base?.id || (draft.version ?? 0) > (base?.version ?? 0));

  const send = useMutation({
    gcTime: 0,
    mutationFn: async (mode: "DRAFT" | "SUBMIT") => {
      const mediaIds = form.files.map((f) => f.mediaId);
      // In group work only a draft that is still there is edited, with the version these words were started from.
      const open = group ? (draft ? base : null) : pinDraft(draft);
      if (open) {
        // An open draft: write what is on screen, then hand it in (both steps are safe to repeat).
        const saved = await editSubmission(schoolId, assignment.id, open.id, {
          textContent: form.text.trim(),
          mediaIds,
          ...(group ? { expectedVersion: open.version } : {}),
        });
        setBase(pinDraft(saved));
        return mode === "SUBMIT" ? handInSubmission(schoolId, assignment.id, open.id) : saved;
      }
      const intent: HandInIntent = { assignmentId: assignment.id, studentId: forChild ? studentId : "", text: form.text, mediaIds, mode, groupId };
      return startSubmission(schoolId, assignment.id, tracker.current.begin(intent));
    },
    onSuccess: async (saved, mode) => {
      tracker.current.succeeded();
      setError(null);
      setStale(false);
      setBase(mode === "SUBMIT" ? null : pinDraft(saved));
      toast.success(t(mode === "SUBMIT" ? "handedIn" : "saved"));
      await queryClient.invalidateQueries({ queryKey: ak.all });
      if (mode === "SUBMIT") setForm(handInFromDraft(undefined));
    },
    onError: (caught) => {
      setStale(group && isStaleGroupWork(caught instanceof ApiRequestError ? caught.problem?.code : undefined));
      setError(errorMessage(caught, t("failed")));
    },
  });

  /** Takes the group's latest version: their words replace the screen's, or the screen's will replace theirs on saving. */
  async function loadLatest(keepMine: boolean) {
    await queryClient.refetchQueries({ queryKey: ak.attempts(schoolId, assignment.id, studentId) });
    const attempts = queryClient.getQueryData<Submission[]>(ak.attempts(schoolId, assignment.id, studentId));
    const last = attempts?.[attempts.length - 1];
    const latest = last?.status === "DRAFT" ? last : undefined;
    if (!keepMine) setForm(handInFromDraft(latest));
    setBase(pinDraft(latest));
    setStale(false);
    setError(null);
  }

  const problems = handInProblems(assignment, { text: form.text, files: form.files }, tried === "submit");
  const problemText = (p: HandInProblem) => tp(`handIn.${p}`, { max: p === "textTooLong" ? MAX_SUBMISSION_TEXT : MAX_FILES });

  function go(mode: "DRAFT" | "SUBMIT") {
    setError(null);
    setTried(mode === "SUBMIT" ? "submit" : "draft");
    const found = handInProblems(assignment, { text: form.text, files: form.files }, mode === "SUBMIT");
    if (found.length > 0) return;
    send.mutate(mode);
  }

  return (
    <form
      noValidate
      className="flex flex-col gap-4 rounded-2xl border bg-card p-5"
      onSubmit={(event) => {
        event.preventDefault();
        go("SUBMIT");
      }}
      data-testid="assignment-handin"
    >
      <h2 className="text-lg font-bold">{t(group ? "groupTitle" : draft ? "continueTitle" : forChild ? "titleForChild" : "title")}</h2>
      {group ? <p className="text-sm text-muted-foreground">{t("groupHelp")}</p> : null}
      {changedElsewhere || stale ? (
        <div role="status" className="flex flex-wrap items-center gap-3 rounded-2xl border border-warning/60 bg-warning/15 p-3 text-sm" data-testid="assignment-handin-changed">
          <p className="min-w-0 flex-1">{t("changedByGroup")}</p>
          <Button type="button" variant="outline" onClick={() => void loadLatest(false)}>
            {t("loadLatest")}
          </Button>
          <Button type="button" variant="outline" onClick={() => void loadLatest(true)}>
            {t("keepMine")}
          </Button>
        </div>
      ) : null}
      {acceptsText(types) ? (
        <FormField label={t("text")} hint={t("textHint")}>
          {(props) => <Textarea {...props} rows={8} value={form.text} onChange={(e) => setForm({ ...form, text: e.target.value })} data-testid="assignment-text" />}
        </FormField>
      ) : null}
      {acceptsFiles(types) && fileKind ? (
        <FileField
          schoolId={schoolId}
          purpose="SUBMISSION"
          legend={t(`files.${fileKind}`)}
          files={form.files}
          onChange={(files) => setForm({ ...form, files })}
          allowedMimeTypes={submissionMimeTypes(types)}
          disabled={send.isPending}
          testId="assignment-handin-files"
        />
      ) : null}
      {tried && problems.length > 0 ? (
        <ul role="alert" className="text-sm font-medium text-destructive">
          {problems.map((p) => (
            <li key={p}>{problemText(p)}</li>
          ))}
        </ul>
      ) : null}
      {error ? (
        <p role="alert" className="rounded-2xl bg-destructive/10 p-3 text-sm font-medium text-destructive" data-testid="assignment-handin-error">
          {error}
        </p>
      ) : null}
      <div className="flex flex-wrap gap-2">
        <Button type="submit" size="lg" disabled={send.isPending} data-testid="assignment-handin-submit">
          {send.isPending && send.variables === "SUBMIT" ? <Loader2Icon className="animate-spin motion-reduce:animate-none" aria-hidden /> : <SendIcon aria-hidden />}
          {t("handIn")}
        </Button>
        <Button type="button" variant="outline" size="lg" disabled={send.isPending} onClick={() => go("DRAFT")} data-testid="assignment-handin-draft">
          {t("saveDraft")}
        </Button>
      </div>
      <p className="text-sm text-muted-foreground">{t("lateNote")}</p>
    </form>
  );
}
