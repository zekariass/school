"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { ClipboardListIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useRef, useState } from "react";
import { toast } from "sonner";
import { FormField } from "@/components/console/form-field";
import { CheckboxField, SelectField } from "@/components/school/fields";
import { FormDialog } from "@/components/school/form-dialog";
import { StudentAvatar } from "@/components/school/student-avatar";
import { Input } from "@/components/ui/input";
import { Textarea } from "@/components/ui/textarea";
import { errorMessage } from "@/lib/console/errors";
import { newIdempotencyKey } from "@/lib/console/idempotency";
import { ak, ASSIGNMENTS_GC_MS, createAssignment, updateAssignment } from "@/lib/assignments/queries";
import {
  buildCreateBody,
  buildUpdateBody,
  formFromAssignment,
  formProblems,
  hasChanges,
  initialForm,
  submissionFingerprint,
  type AssignmentFormState,
  type FormProblem,
} from "@/lib/assignments/form";
import type { Assignment, SubmissionType } from "@/lib/assignments/types";
import { ASSIGNMENT_TYPES, ATTACHMENT_MIME_TYPES, MAX_ATTEMPTS, MAX_FILES, MAX_INSTRUCTIONS, MAX_TARGETS, MAX_TITLE, MIN_ATTEMPTS, SUBMISSION_TYPES } from "@/lib/assignments/view";
import { fetchRoster, fetchSubjects, sk } from "@/lib/school/queries";
import { cn } from "@/lib/utils";
import { FileField } from "./file-field";
import { ChipCheck } from "@/components/ui/chip";

export type AssignmentFormMode = { kind: "create"; classId: string } | { kind: "edit"; assignment: Assignment };

/**
 * The teacher's form: a new assignment (kept as a draft, published now or scheduled) or the edit of an existing one. Dates are
 * picked on the school's clock. Once an assignment is published its type, subject, submission types and audience are fixed
 * (the API says so with 409); the form shows them read-only then. Everything the API refuses comes back as its own sentence,
 * and the form keeps what was typed.
 */
export function AssignmentFormDialog({
  schoolId,
  timeZone,
  mode,
  subjectIds,
  onClose,
  onDone,
}: {
  schoolId: string;
  timeZone: string;
  mode: AssignmentFormMode;
  /** The subjects the class has (`ClassView.subjectIds`). */
  subjectIds: readonly string[];
  onClose: () => void;
  onDone?: (assignment: Assignment) => void;
}) {
  const t = useTranslations("school.assignments.form");
  const tp = useTranslations("school.assignments.problems");
  const tt = useTranslations("school.assignments.types");
  const ts = useTranslations("school.assignments.submissionTypes");
  const queryClient = useQueryClient();
  const editing = mode.kind === "edit";
  const classId = mode.kind === "create" ? mode.classId : mode.assignment.classId;
  const locked = editing && (mode.assignment.status === "PUBLISHED" || mode.assignment.status === "CLOSED");
  const [state, setState] = useState<AssignmentFormState>(() => (mode.kind === "edit" ? formFromAssignment(mode.assignment, timeZone) : initialForm()));
  const [showProblems, setShowProblems] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const key = useRef<{ fingerprint: string; key: string } | null>(null);

  const subjects = useQuery({ queryKey: sk.subjects(schoolId), queryFn: () => fetchSubjects(schoolId), staleTime: 5 * 60_000, gcTime: ASSIGNMENTS_GC_MS });
  const roster = useQuery({
    queryKey: sk.classRoster(schoolId, classId),
    queryFn: () => fetchRoster(schoolId, classId),
    enabled: state.audience === "some",
    staleTime: 60_000,
    gcTime: ASSIGNMENTS_GC_MS,
  });
  const classSubjects = (subjects.data ?? []).filter((s) => subjectIds.includes(s.id));
  const problems = formProblems(state, timeZone, !editing);
  const set = (patch: Partial<AssignmentFormState>) => setState((prev) => ({ ...prev, ...patch }));
  const problemText = (p: FormProblem) => tp(p, { max: p === "titleTooLong" ? MAX_TITLE : p === "instructionsTooLong" ? MAX_INSTRUCTIONS : p === "tooManyStudents" ? MAX_TARGETS : MAX_FILES });
  const fieldError = (...which: FormProblem[]) => {
    const found = showProblems ? problems.find((p) => which.includes(p)) : undefined;
    return found ? problemText(found) : null;
  };

  const save = useMutation({
    gcTime: 0,
    mutationFn: async () => {
      if (mode.kind === "create") {
        const body = buildCreateBody(state, classId, timeZone);
        const fingerprint = submissionFingerprint(body);
        if (!key.current || key.current.fingerprint !== fingerprint) key.current = { fingerprint, key: newIdempotencyKey() };
        return createAssignment(schoolId, body, key.current.key);
      }
      const body = buildUpdateBody(state, mode.assignment, timeZone);
      if (!hasChanges(body)) return mode.assignment;
      return updateAssignment(schoolId, mode.assignment.id, body);
    },
    onSuccess: async (assignment) => {
      key.current = null;
      toast.success(t(editing ? "saved" : state.publish === "draft" ? "created" : "published"));
      await queryClient.invalidateQueries({ queryKey: ak.all });
      onDone?.(assignment);
      onClose();
    },
    onError: (e) => setError(errorMessage(e, t("failed"))),
  });

  function submit() {
    setError(null);
    if (problems.length > 0) {
      setShowProblems(true);
      return;
    }
    save.mutate();
  }

  const toggleType = (type: SubmissionType) =>
    set({ submissionTypes: state.submissionTypes.includes(type) ? state.submissionTypes.filter((x) => x !== type) : [...state.submissionTypes, type] });
  const toggleStudent = (id: string) => set({ studentIds: state.studentIds.includes(id) ? state.studentIds.filter((x) => x !== id) : [...state.studentIds, id] });

  return (
    <FormDialog
      title={t(editing ? "editTitle" : "newTitle")}
      description={locked ? t("lockedHelp") : t("help")}
      icon={ClipboardListIcon}
      submitLabel={editing ? t("save") : state.publish === "draft" ? t("saveDraft") : state.publish === "now" ? t("publishNow") : t("schedule")}
      pending={save.isPending}
      error={error}
      onSubmit={submit}
      onClose={onClose}
      className="sm:max-w-2xl"
    >
      <div className="flex flex-col gap-4" data-testid="assignment-form">
        <FormField label={t("title")} error={fieldError("titleRequired", "titleTooLong")}>
          {(props) => <Input {...props} value={state.title} maxLength={MAX_TITLE} onChange={(e) => set({ title: e.target.value })} data-testid="assignment-title" />}
        </FormField>
        <FormField label={t("instructions")} hint={t("instructionsHint")} error={fieldError("instructionsTooLong")}>
          {(props) => <Textarea {...props} rows={5} value={state.instructions} onChange={(e) => set({ instructions: e.target.value })} data-testid="assignment-instructions" />}
        </FormField>

        <div className="grid gap-4 sm:grid-cols-2">
          <SelectField
            label={t("type")}
            value={state.assignmentType}
            onChange={(v) => set({ assignmentType: v as AssignmentFormState["assignmentType"] })}
            options={ASSIGNMENT_TYPES.map((value) => ({ value, label: tt(value) }))}
            disabled={locked}
          />
          <SelectField
            label={t("subject")}
            value={state.subjectId}
            onChange={(subjectId) => set({ subjectId })}
            options={classSubjects.map((s) => ({ value: s.id, label: s.name }))}
            noneLabel={t("noSubject")}
            hint={t("subjectHint")}
            disabled={locked}
          />
        </div>

        <fieldset className="flex flex-col gap-1" disabled={locked} aria-describedby="assignment-types-hint">
          <legend className="text-sm font-medium">{t("submissionTypes")}</legend>
          <p id="assignment-types-hint" className="text-sm text-muted-foreground">
            {t("submissionTypesHint")}
          </p>
          {SUBMISSION_TYPES.map((type) => (
            <CheckboxField key={type} label={ts(type)} checked={state.submissionTypes.includes(type)} onChange={() => toggleType(type)} disabled={locked} />
          ))}
          {fieldError("typesRequired") ? (
            <p role="alert" className="text-sm font-medium text-destructive">
              {fieldError("typesRequired")}
            </p>
          ) : null}
        </fieldset>

        <div className="grid gap-4 sm:grid-cols-2">
          <FormField label={t("due")} hint={t("dueHint")} error={fieldError("dueInvalid")}>
            {(props) => <Input {...props} type="datetime-local" value={state.dueLocal} onChange={(e) => set({ dueLocal: e.target.value })} data-testid="assignment-due" />}
          </FormField>
          <FormField label={t("attempts")} hint={t("attemptsHint")} error={fieldError("attemptsInvalid")}>
            {(props) => (
              <Input
                {...props}
                type="number"
                inputMode="numeric"
                min={MIN_ATTEMPTS}
                max={MAX_ATTEMPTS}
                value={state.maxAttempts}
                onChange={(e) => set({ maxAttempts: e.target.value })}
                data-testid="assignment-attempts"
              />
            )}
          </FormField>
        </div>

        <CheckboxField label={t("allowLate")} hint={t("allowLateHint")} checked={state.allowLate} onChange={(allowLate) => set({ allowLate })} />
        {state.allowLate ? (
          <FormField label={t("lateUntil")} hint={t("lateUntilHint")} error={fieldError("lateUntilInvalid")}>
            {(props) => <Input {...props} type="datetime-local" value={state.lateUntilLocal} onChange={(e) => set({ lateUntilLocal: e.target.value })} data-testid="assignment-late-until" />}
          </FormField>
        ) : null}
        <p className="text-sm text-muted-foreground">{t("zoneNote", { zone: timeZone })}</p>

        <CheckboxField label={t("groupWork")} hint={t("groupWorkHint")} checked={state.groupWork} onChange={(groupWork) => set({ groupWork })} disabled={locked} />

        <fieldset className="flex flex-col gap-2" disabled={locked}>
          <legend className="text-sm font-medium">{t("audience")}</legend>
          <div role="radiogroup" aria-label={t("audience")} className="flex flex-wrap gap-2">
            {(["all", "some"] as const).map((value) => (
              <button
                key={value}
                type="button"
                role="radio"
                aria-checked={state.audience === value}
                disabled={locked}
                onClick={() => set({ audience: value })}
                data-testid={`assignment-audience-${value}`}
                className={cn(
                  "inline-flex min-h-11 items-center justify-center gap-2 rounded-md border-[1.5px] px-4 text-sm font-medium",
                  state.audience === value ? "border-2 border-primary bg-primary-soft text-brand" : "border-input bg-raised hover:bg-pressed",
                )}
              >
                <ChipCheck selected={state.audience === value} />
                {t(`audienceChoice.${value}`)}
              </button>
            ))}
          </div>
          {state.audience === "some" ? (
            <div className="flex flex-col gap-2">
              {roster.isPending ? (
                <p role="status" className="text-sm text-muted-foreground">
                  {t("rosterLoading")}
                </p>
              ) : roster.isError ? (
                <p role="alert" className="text-sm font-medium text-destructive">
                  {errorMessage(roster.error, t("rosterFailed"))}
                </p>
              ) : (
                <ul className="max-h-48 overflow-y-auto rounded-lg border" data-testid="assignment-students">
                  {roster.data.map((student) => (
                    <li key={student.studentId}>
                      <label className="flex min-h-12 cursor-pointer items-center gap-3 px-3 py-1.5 hover:bg-accent">
                        <input
                          type="checkbox"
                          className="size-5 accent-primary"
                          checked={state.studentIds.includes(student.studentId)}
                          disabled={locked}
                          onChange={() => toggleStudent(student.studentId)}
                          data-testid="assignment-student"
                        />
                        <StudentAvatar id={student.studentId} name={student.displayName} mediaId={student.avatar?.id} size={32} />
                        <span className="min-w-0 flex-1 truncate font-medium">{student.displayName}</span>
                      </label>
                    </li>
                  ))}
                </ul>
              )}
              <p className="text-xs text-muted-foreground" aria-live="polite">
                {t("chosenCount", { count: state.studentIds.length, max: MAX_TARGETS })}
              </p>
              {fieldError("studentsRequired", "tooManyStudents") ? (
                <p role="alert" className="text-sm font-medium text-destructive">
                  {fieldError("studentsRequired", "tooManyStudents")}
                </p>
              ) : null}
            </div>
          ) : null}
        </fieldset>

        <FileField
          schoolId={schoolId}
          purpose="ASSIGNMENT"
          legend={t("files")}
          files={state.files}
          onChange={(files) => set({ files })}
          allowedMimeTypes={ATTACHMENT_MIME_TYPES}
          testId="assignment-attachments"
        />
        {fieldError("tooManyFiles") ? (
          <p role="alert" className="text-sm font-medium text-destructive">
            {fieldError("tooManyFiles")}
          </p>
        ) : null}

        {!editing ? (
          <fieldset className="flex flex-col gap-2">
            <legend className="text-sm font-medium">{t("publishing")}</legend>
            <div role="radiogroup" aria-label={t("publishing")} className="flex flex-wrap gap-2">
              {(["draft", "now", "later"] as const).map((value) => (
                <button
                  key={value}
                  type="button"
                  role="radio"
                  aria-checked={state.publish === value}
                  onClick={() => set({ publish: value })}
                  data-testid={`assignment-publish-${value}`}
                  className={cn(
                    "inline-flex min-h-11 items-center justify-center gap-2 rounded-md border-[1.5px] px-4 text-sm font-medium",
                    state.publish === value ? "border-2 border-primary bg-primary-soft text-brand" : "border-input bg-raised hover:bg-pressed",
                  )}
                >
                  <ChipCheck selected={state.publish === value} />
                  {t(`publishChoice.${value}`)}
                </button>
              ))}
            </div>
            {state.publish === "later" ? (
              <FormField label={t("publishAt")} error={fieldError("publishInvalid")}>
                {(props) => <Input {...props} type="datetime-local" value={state.publishLocal} onChange={(e) => set({ publishLocal: e.target.value })} data-testid="assignment-publish-at" />}
              </FormField>
            ) : null}
          </fieldset>
        ) : null}
      </div>
    </FormDialog>
  );
}
