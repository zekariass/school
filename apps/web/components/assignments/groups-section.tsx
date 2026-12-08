"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { AwardIcon, CalendarClockIcon, CheckCheckIcon, ClockIcon, PencilIcon, PlusIcon, SendIcon, Trash2Icon, UsersIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useEffect, useState } from "react";
import { toast } from "sonner";
import { useFormatInstant } from "@/components/calendar-preference";
import { EmptyNotice, ErrorNotice, LoadingRows } from "@/components/console/states";
import { ConfirmDialog } from "@/components/school/confirm-dialog";
import { StatTile } from "@/components/school/stat-tile";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { errorMessage } from "@/lib/console/errors";
import { gk } from "@/lib/grading/queries";
import type { ExtensionTarget } from "@/lib/assignments/extension";
import { attemptsByGroup, groupCandidates, summarizeGroups } from "@/lib/assignments/groups";
import { ak, ASSIGNMENTS_GC_MS, deleteGroup, deleteGroupMark } from "@/lib/assignments/queries";
import type { Assignment, AssignmentGroup } from "@/lib/assignments/types";
import { assignmentActions } from "@/lib/assignments/view";
import { fetchRoster, sk } from "@/lib/school/queries";
import { GroupDialog, GroupMarkDialog } from "./group-dialogs";
import { ReviewDialog } from "./review-dialog";
import { useGroups, useRoster } from "./use-assignments";

type Dialog = { kind: "new" } | { kind: "edit" | "mark" | "review" | "delete" | "unmark"; groupId: string };

/**
 * The groups of a group assignment for its reviewing teachers (the API sends them `groupMaxSize`): form and change groups from
 * the class roster, read each group's shared hand-in, give one feedback and one mark (adjustable per member) and more time.
 * Marks and review follow `capabilities.canReview`; changing follows `capabilities.canEdit`.
 */
export function GroupsSection({ schoolId, timeZone, assignment, onExtend }: { schoolId: string; timeZone: string; assignment: Assignment; onExtend: (target: ExtensionTarget) => void }) {
  const t = useTranslations("school.assignments.groups");
  const tm = useTranslations("school.assignments.mark");
  const queryClient = useQueryClient();
  const actions = assignmentActions(assignment);
  const groups = useGroups(schoolId, assignment.id, true);
  const { query: handIns, entries } = useRoster(schoolId, assignment.id, actions.review);
  const classRoster = useQuery({
    queryKey: sk.classRoster(schoolId, assignment.classId),
    queryFn: () => fetchRoster(schoolId, assignment.classId),
    staleTime: 60_000,
    gcTime: ASSIGNMENTS_GC_MS,
  });
  const [dialog, setDialog] = useState<Dialog | null>(null);
  const [error, setError] = useState<string | null>(null);

  // Every page of hand-ins is needed: a group's work is found through its members' rows.
  const { hasNextPage, isFetchingNextPage, isError, fetchNextPage } = handIns;
  useEffect(() => {
    if (hasNextPage && !isFetchingNextPage && !isError) void fetchNextPage();
  }, [hasNextPage, isFetchingNextPage, isError, fetchNextPage]);

  const list = groups.data ?? [];
  const attempts = attemptsByGroup(entries);
  const summary = summarizeGroups(list);
  const target = dialog && dialog.kind !== "new" ? list.find((g) => g.id === dialog.groupId) : undefined;
  const without = groupCandidates(classRoster.data ?? [], assignment, list).filter((c) => !c.otherGroup);

  const close = () => {
    setDialog(null);
    setError(null);
  };
  const remove = useMutation({
    gcTime: 0,
    mutationFn: ({ kind, groupId }: { kind: "delete" | "unmark"; groupId: string }) =>
      kind === "delete" ? deleteGroup(schoolId, assignment.id, groupId) : deleteGroupMark(schoolId, assignment.id, groupId),
    onSuccess: async (_data, { kind }) => {
      await queryClient.invalidateQueries({ queryKey: ak.all });
      // A group mark may feed the gradebook (the assignment counts in it).
      await queryClient.invalidateQueries({ queryKey: gk.all });
      toast.success(t(kind === "delete" ? "deleted" : "markRemoved"));
      close();
    },
    onError: (e) => setError(errorMessage(e, t("failed"))),
  });
  const reviewing = dialog?.kind === "review" ? attempts.get(dialog.groupId) : undefined;

  return (
    <section aria-labelledby="assignment-groups-title" className="flex flex-col gap-4" data-testid="assignment-groups">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h2 id="assignment-groups-title" className="text-xl font-bold">
            {t("title")}
          </h2>
          <p className="text-sm text-muted-foreground">{t("help", { max: assignment.groupMaxSize ?? 0 })}</p>
        </div>
        {actions.edit ? (
          <Button type="button" onClick={() => setDialog({ kind: "new" })} data-testid="group-new">
            <PlusIcon aria-hidden />
            {t("new")}
          </Button>
        ) : null}
      </div>

      {groups.isPending ? (
        <LoadingRows rows={3} />
      ) : groups.isError ? (
        <ErrorNotice message={errorMessage(groups.error, t("loadFailed"))} onRetry={() => void groups.refetch()} />
      ) : list.length === 0 ? (
        <EmptyNotice icon={UsersIcon}>{t("empty")}</EmptyNotice>
      ) : (
        <>
          {actions.review ? (
            <div className="grid grid-cols-2 gap-3 lg:grid-cols-4">
              <StatTile icon={UsersIcon} tone="sky" value={summary.total} label={t("summary.total")} testId="group-summary-total" />
              <StatTile icon={CheckCheckIcon} tone="meadow" value={summary.handedIn} label={t("summary.handedIn")} testId="group-summary-handed-in" />
              <StatTile icon={SendIcon} tone="grape" value={summary.toReview} label={t("summary.toReview")} testId="group-summary-to-review" />
              <StatTile icon={ClockIcon} tone="sunshine" value={summary.notStarted} label={t("summary.notStarted")} testId="group-summary-not-started" />
            </div>
          ) : null}
          {handIns.isError ? <ErrorNotice message={errorMessage(handIns.error, t("loadFailed"))} onRetry={() => void handIns.refetch()} /> : null}
          <ul className="grid gap-3 md:grid-cols-2">
            {list.map((group) => (
              <GroupCard
                key={group.id}
                group={group}
                timeZone={timeZone}
                canEdit={actions.edit}
                canExtend={actions.edit && !!assignment.dueAt}
                canMark={actions.review && actions.edit}
                canReview={!!attempts.get(group.id)?.capabilities.canReview}
                onAction={(kind) => setDialog({ kind, groupId: group.id })}
                onExtend={() => onExtend({ groupId: group.id })}
              />
            ))}
          </ul>
        </>
      )}
      {classRoster.data && without.length > 0 ? (
        <p className="rounded-2xl border border-warning/60 bg-warning/15 p-3 text-sm" data-testid="group-without">
          {t("without", { names: without.map((c) => c.displayName).join(", ") })}
        </p>
      ) : null}

      {dialog?.kind === "new" ? <GroupDialog schoolId={schoolId} assignment={assignment} groups={list} onClose={close} /> : null}
      {dialog?.kind === "edit" && target ? <GroupDialog schoolId={schoolId} assignment={assignment} groups={list} group={target} onClose={close} /> : null}
      {dialog?.kind === "mark" && target ? <GroupMarkDialog schoolId={schoolId} assignmentId={assignment.id} group={target} onClose={close} /> : null}
      {reviewing && target ? <ReviewDialog schoolId={schoolId} assignmentId={assignment.id} name={target.name} attempt={reviewing} timeZone={timeZone} onClose={close} /> : null}
      {(dialog?.kind === "delete" || dialog?.kind === "unmark") && target ? (
        <ConfirmDialog
          title={dialog.kind === "delete" ? t("deleteTitle") : tm("removeTitle")}
          description={dialog.kind === "delete" ? t("deleteBody") : tm("removeBody")}
          confirmLabel={dialog.kind === "delete" ? t("delete") : tm("remove")}
          pending={remove.isPending}
          error={error}
          onConfirm={() => {
            setError(null);
            remove.mutate({ kind: dialog.kind as "delete" | "unmark", groupId: target.id });
          }}
          onClose={close}
        />
      ) : null}
    </section>
  );
}

function GroupCard({
  group,
  timeZone,
  canEdit,
  canExtend,
  canMark,
  canReview,
  onAction,
  onExtend,
}: {
  group: AssignmentGroup;
  timeZone: string;
  canEdit: boolean;
  canExtend: boolean;
  canMark: boolean;
  canReview: boolean;
  onAction: (kind: "edit" | "mark" | "review" | "delete" | "unmark") => void;
  onExtend: () => void;
}) {
  const t = useTranslations("school.assignments.groups");
  const tm = useTranslations("school.assignments.mark");
  const ts = useTranslations("school.assignments.state");
  const format = useFormatInstant(timeZone);
  const own = group.mark?.studentMarks.filter((m) => m.adjusted) ?? [];
  const nameOf = (id: string) => group.members.find((m) => m.studentId === id)?.displayName ?? t("student");

  return (
    <li className="flex flex-col gap-2 rounded-2xl border bg-card p-4" data-testid="group-card">
      <div className="flex flex-wrap items-center gap-2">
        <h3 className="min-w-0 flex-1 text-lg font-bold">{group.name}</h3>
        <Badge variant="secondary">{ts(group.handInStatus === "NOT_STARTED" ? "notStarted" : (group.handInStatus as "SUBMITTED"))}</Badge>
      </div>
      <p className="text-sm text-muted-foreground">{group.members.length > 0 ? group.members.map((m) => m.displayName ?? t("student")).join(", ") : t("noMembers")}</p>
      {group.mark ? (
        <p className="text-sm font-medium" data-testid="group-mark">
          {tm("is", { score: String(group.mark.score) })}
          {own.length > 0 ? ` · ${own.map((m) => tm("ownIs", { name: nameOf(m.studentId), score: String(m.score) })).join(", ")}` : ""}
        </p>
      ) : null}
      {group.extension ? <p className="text-sm">{t("extendedUntil", { when: format(group.extension.dueAt) })}</p> : null}
      <div className="flex flex-wrap gap-2">
        {canReview ? (
          <Button type="button" size="sm" onClick={() => onAction("review")} data-testid="group-review">
            {t("review")}
          </Button>
        ) : null}
        {canMark ? (
          <Button type="button" size="sm" variant="outline" onClick={() => onAction("mark")} data-testid="group-mark-open">
            <AwardIcon aria-hidden />
            {group.mark ? tm("change") : tm("give")}
          </Button>
        ) : null}
        {canMark && group.mark ? (
          <Button type="button" size="sm" variant="outline" onClick={() => onAction("unmark")} data-testid="group-unmark">
            {tm("remove")}
          </Button>
        ) : null}
        {canExtend ? (
          <Button type="button" size="sm" variant="outline" onClick={onExtend} data-testid="group-extend">
            <CalendarClockIcon aria-hidden />
            {t("moreTime")}
          </Button>
        ) : null}
        {canEdit ? (
          <>
            <Button type="button" size="sm" variant="outline" onClick={() => onAction("edit")} data-testid="group-edit">
              <PencilIcon aria-hidden />
              {t("edit")}
            </Button>
            <Button type="button" size="sm" variant="outline" onClick={() => onAction("delete")} data-testid="group-delete">
              <Trash2Icon aria-hidden />
              {t("delete")}
            </Button>
          </>
        ) : null}
      </div>
    </li>
  );
}
