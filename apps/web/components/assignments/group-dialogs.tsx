"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { AwardIcon, UsersIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useRef, useState } from "react";
import { toast } from "sonner";
import { FormField } from "@/components/console/form-field";
import { LoadingRows } from "@/components/console/states";
import { FormDialog } from "@/components/school/form-dialog";
import { Input } from "@/components/ui/input";
import { errorMessage } from "@/lib/console/errors";
import { newIdempotencyKey } from "@/lib/console/idempotency";
import { submissionFingerprint } from "@/lib/assignments/form";
import { groupCandidates, groupProblems, markBody, markForm, MAX_GROUP_NAME, parseScore, type MarkForm } from "@/lib/assignments/groups";
import { ak, ASSIGNMENTS_GC_MS, createGroup, putGroupMark, updateGroup } from "@/lib/assignments/queries";
import type { Assignment, AssignmentGroup } from "@/lib/assignments/types";
import { fetchRoster, sk } from "@/lib/school/queries";

/**
 * A new group, or a change of one: a short label and members picked from the class roster. A student already in another group
 * cannot be picked. The size limit is the API's (`groupMaxSize`).
 */
export function GroupDialog({
  schoolId,
  assignment,
  groups,
  group,
  onClose,
}: {
  schoolId: string;
  assignment: Assignment;
  groups: readonly AssignmentGroup[];
  group?: AssignmentGroup;
  onClose: () => void;
}) {
  const t = useTranslations("school.assignments.groups");
  const queryClient = useQueryClient();
  const [name, setName] = useState(group?.name ?? "");
  const [memberIds, setMemberIds] = useState<string[]>(() => group?.members.map((m) => m.studentId) ?? []);
  const [tried, setTried] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const key = useRef<{ fingerprint: string; key: string } | null>(null);
  const roster = useQuery({
    queryKey: sk.classRoster(schoolId, assignment.classId),
    queryFn: () => fetchRoster(schoolId, assignment.classId),
    staleTime: 60_000,
    gcTime: ASSIGNMENTS_GC_MS,
  });
  const max = assignment.groupMaxSize;
  const problems = groupProblems({ name, memberIds }, max);
  const candidates = groupCandidates(roster.data ?? [], assignment, groups, group?.id);

  const save = useMutation({
    gcTime: 0,
    mutationFn: async () => {
      const body = { name: name.trim(), memberIds };
      if (group) return updateGroup(schoolId, assignment.id, group.id, body);
      const fingerprint = submissionFingerprint(body);
      if (!key.current || key.current.fingerprint !== fingerprint) key.current = { fingerprint, key: newIdempotencyKey() };
      return createGroup(schoolId, assignment.id, body, key.current.key);
    },
    onSuccess: async () => {
      key.current = null;
      await queryClient.invalidateQueries({ queryKey: ak.all });
      toast.success(t("saved"));
      onClose();
    },
    onError: (e) => setError(errorMessage(e, t("failed"))),
  });

  return (
    <FormDialog
      title={t(group ? "editTitle" : "newTitle")}
      description={group ? t("editHelp") : t("newHelp")}
      icon={UsersIcon}
      pending={save.isPending}
      error={error}
      onSubmit={() => {
        setError(null);
        setTried(true);
        if (problems.length === 0) save.mutate();
      }}
      onClose={onClose}
    >
      <div className="flex flex-col gap-4" data-testid="group-form">
        <FormField label={t("name")} hint={t("nameHint")} error={tried && (problems.includes("nameRequired") || problems.includes("nameTooLong")) ? t("problems.name", { max: MAX_GROUP_NAME }) : null}>
          {(props) => <Input {...props} value={name} maxLength={MAX_GROUP_NAME} onChange={(e) => setName(e.target.value)} data-testid="group-name" />}
        </FormField>
        <fieldset className="flex flex-col gap-2">
          <legend className="text-sm font-medium">{t("members")}</legend>
          {roster.isPending ? (
            <LoadingRows rows={3} />
          ) : roster.isError ? (
            <p role="alert" className="text-sm font-medium text-destructive">
              {errorMessage(roster.error, t("rosterFailed"))}
            </p>
          ) : (
            <ul className="max-h-60 overflow-y-auto rounded-xl border">
              {candidates.map((student) => {
                const checked = memberIds.includes(student.studentId);
                return (
                  <li key={student.studentId}>
                    <label className="flex min-h-12 cursor-pointer items-center gap-3 px-3 py-1.5 hover:bg-accent">
                      <input
                        type="checkbox"
                        className="size-5 accent-primary"
                        checked={checked}
                        disabled={!!student.otherGroup}
                        onChange={() => setMemberIds(checked ? memberIds.filter((id) => id !== student.studentId) : [...memberIds, student.studentId])}
                        data-testid="group-member"
                      />
                      <span className="min-w-0 flex-1 truncate font-medium">{student.displayName}</span>
                      {student.otherGroup ? <span className="text-xs text-muted-foreground">{t("inGroup", { group: student.otherGroup })}</span> : null}
                    </label>
                  </li>
                );
              })}
            </ul>
          )}
          <p className="text-xs text-muted-foreground" aria-live="polite">
            {t("chosen", { count: memberIds.length, max: max ?? memberIds.length })}
          </p>
          {problems.includes("tooManyMembers") ? (
            <p role="alert" className="text-sm font-medium text-destructive">
              {t("problems.tooMany", { max: max ?? 0 })}
            </p>
          ) : null}
        </fieldset>
      </div>
    </FormDialog>
  );
}

/**
 * One mark for the group, with an own mark for a member where the teacher wants one. Only teachers read marks here; the numbers
 * live in this dialog's memory.
 */
export function GroupMarkDialog({ schoolId, assignmentId, group, onClose }: { schoolId: string; assignmentId: string; group: AssignmentGroup; onClose: () => void }) {
  const t = useTranslations("school.assignments.mark");
  const queryClient = useQueryClient();
  const [form, setForm] = useState<MarkForm>(() => markForm(group));
  const [tried, setTried] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const save = useMutation({
    gcTime: 0,
    mutationFn: () => putGroupMark(schoolId, assignmentId, group.id, markBody(form, group.members)!),
    onSuccess: async () => {
      await queryClient.invalidateQueries({ queryKey: ak.all });
      toast.success(t("saved"));
      onClose();
    },
    onError: (e) => setError(errorMessage(e, t("failed"))),
  });
  const invalid = (raw: string, required: boolean) => tried && (required || raw.trim() !== "") && parseScore(raw) === null;

  return (
    <FormDialog
      title={t("title", { group: group.name })}
      description={t("help")}
      icon={AwardIcon}
      pending={save.isPending}
      error={error}
      onSubmit={() => {
        setError(null);
        setTried(true);
        if (markBody(form, group.members)) save.mutate();
      }}
      onClose={onClose}
    >
      <div className="flex flex-col gap-4" data-testid="group-mark-form">
        <FormField label={t("score")} error={invalid(form.score, true) ? t("invalid") : null}>
          {(props) => <Input {...props} inputMode="decimal" value={form.score} onChange={(e) => setForm({ ...form, score: e.target.value })} data-testid="group-score" />}
        </FormField>
        {group.members.length > 0 ? (
          <fieldset className="flex flex-col gap-3">
            <legend className="text-sm font-medium">{t("own")}</legend>
            <p className="text-sm text-muted-foreground">{t("ownHint")}</p>
            {group.members.map((member) => {
              const typed = form.own[member.studentId] ?? "";
              return (
                <FormField key={member.studentId} label={member.displayName ?? t("student")} error={invalid(typed, false) ? t("invalid") : null}>
                  {(props) => <Input {...props} inputMode="decimal" value={typed} onChange={(e) => setForm({ ...form, own: { ...form.own, [member.studentId]: e.target.value } })} data-testid="group-own-score" />}
                </FormField>
              );
            })}
          </fieldset>
        ) : null}
      </div>
    </FormDialog>
  );
}
