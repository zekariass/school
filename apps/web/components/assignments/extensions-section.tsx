"use client";

import { useMutation, useQueryClient } from "@tanstack/react-query";
import { CalendarClockIcon, PencilIcon, PlusIcon, Trash2Icon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { toast } from "sonner";
import { useFormatInstant } from "@/components/calendar-preference";
import { ErrorNotice, LoadingRows, LoadMore } from "@/components/console/states";
import { ConfirmDialog } from "@/components/school/confirm-dialog";
import { Button } from "@/components/ui/button";
import { errorMessage } from "@/lib/console/errors";
import type { ExtensionTarget } from "@/lib/assignments/extension";
import { ak, deleteExtension } from "@/lib/assignments/queries";
import type { Assignment, Extension } from "@/lib/assignments/types";
import { useExtensionTargets } from "./extension-dialog";
import { useExtensions } from "./use-assignments";

/**
 * The individual deadlines of an assignment, for the teachers who may change it (`capabilities.canEdit`): who has more time,
 * until when and why. Classmates and families never get this list from the API.
 */
export function ExtensionsSection({ schoolId, timeZone, assignment, onExtend }: { schoolId: string; timeZone: string; assignment: Assignment; onExtend: (target?: ExtensionTarget) => void }) {
  const t = useTranslations("school.assignments.extensions");
  const format = useFormatInstant(timeZone);
  const queryClient = useQueryClient();
  const { query, items } = useExtensions(schoolId, assignment.id, true);
  const { targets } = useExtensionTargets(schoolId, assignment);
  const [removing, setRemoving] = useState<Extension | null>(null);
  const [error, setError] = useState<string | null>(null);
  const label = (x: Extension) => targets.find((target) => target.id === (x.studentId ?? x.groupId))?.label ?? t(x.groupId ? "unknownGroup" : "unknownStudent");

  const remove = useMutation({
    gcTime: 0,
    mutationFn: (id: string) => deleteExtension(schoolId, assignment.id, id),
    onSuccess: async () => {
      await queryClient.invalidateQueries({ queryKey: ak.all });
      toast.success(t("removed"));
      setRemoving(null);
    },
    onError: (e) => setError(errorMessage(e, t("failed"))),
  });

  return (
    <section aria-labelledby="assignment-extensions-title" className="flex flex-col gap-3" data-testid="assignment-extensions">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h2 id="assignment-extensions-title" className="text-xl font-bold">
            {t("title")}
          </h2>
          <p className="text-sm text-muted-foreground">{t("help")}</p>
        </div>
        <Button type="button" variant="outline" onClick={() => onExtend()} data-testid="extension-new">
          <PlusIcon aria-hidden />
          {t("add")}
        </Button>
      </div>
      {query.isPending ? (
        <LoadingRows rows={1} />
      ) : query.isError ? (
        <ErrorNotice message={errorMessage(query.error, t("loadFailed"))} onRetry={() => void query.refetch()} />
      ) : items.length === 0 ? (
        <p role="status" className="text-sm text-muted-foreground">
          {t("none")}
        </p>
      ) : (
        <ul className="flex flex-col gap-2">
          {items.map((x) => (
            <li key={x.id} className="flex flex-wrap items-center gap-3 rounded-2xl border bg-card p-3" data-testid="extension-row">
              <CalendarClockIcon className="size-5 text-primary" aria-hidden />
              <div className="min-w-0 flex-1">
                <p className="font-medium">{label(x)}</p>
                <p className="text-sm text-muted-foreground">
                  {t("until", { when: format(x.dueAt) })}
                  {x.lateUntil ? ` · ${t("lateTo", { when: format(x.lateUntil) })}` : ""}
                  {` · ${t(`reasons.${x.reasonCode}`)}`}
                </p>
              </div>
              <Button type="button" size="sm" variant="outline" onClick={() => onExtend(x.groupId ? { groupId: x.groupId } : { studentId: x.studentId! })} data-testid="extension-edit">
                <PencilIcon aria-hidden />
                {t("edit")}
              </Button>
              <Button type="button" size="sm" variant="outline" onClick={() => setRemoving(x)} data-testid="extension-remove">
                <Trash2Icon aria-hidden />
                {t("remove")}
              </Button>
            </li>
          ))}
        </ul>
      )}
      <LoadMore hasMore={!!query.hasNextPage} loading={query.isFetchingNextPage} onClick={() => void query.fetchNextPage()} />
      {removing ? (
        <ConfirmDialog
          title={t("removeTitle")}
          description={t("removeBody")}
          confirmLabel={t("remove")}
          pending={remove.isPending}
          error={error}
          onConfirm={() => {
            setError(null);
            remove.mutate(removing.id);
          }}
          onClose={() => {
            setRemoving(null);
            setError(null);
          }}
        />
      ) : null}
    </section>
  );
}
