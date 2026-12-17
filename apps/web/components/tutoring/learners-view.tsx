"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { BabyIcon, PencilIcon, PlusIcon, SchoolIcon, Trash2Icon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useState } from "react";
import { EmptyNotice, ErrorNotice, LoadingRows } from "@/components/console/states";
import { ConfirmDialog } from "@/components/school/confirm-dialog";
import { PageHeader } from "@/components/school/page-header";
import { useProblemText } from "@/components/tutors/shared";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card, CardContent } from "@/components/ui/card";
import { localName } from "@/lib/tutor-directory/view";
import { LEARNERS_MAX, mayAddLearner, mayChangeLearner, mayDeleteLearner, splitLearners } from "@/lib/tutoring/learners";
import { LEARNERS_GC_MS, OWN_STALE_MS, deleteLearner, fetchLearners, tgk } from "@/lib/tutoring/queries";
import type { Learner } from "@/lib/tutoring/types";
import { LearnerDialog, monthName } from "./learner-dialog";
import { TutoringArea } from "./tutoring-area";

/**
 * "My children": the learners of this adult. Children the adult is linked to through a school are read only ("From your
 * school", the link is the school's); children the adult added can be edited and removed, and the API refuses a removal while a
 * lesson is still ahead. A child's first name, age and grade live in TanStack memory only (`LEARNERS_GC_MS`): never in an
 * address (ids only), storage, a title, a toast or a log.
 */
export function LearnersView({ now }: { now?: { year: number; month: number } }) {
  return <TutoringArea>{() => <Learners {...(now ? { now } : {})} />}</TutoringArea>;
}

function Learners({ now }: { now?: { year: number; month: number } }) {
  const t = useTranslations("tutoring.learners");
  const problemText = useProblemText();
  const learners = useQuery({ queryKey: tgk.learners, queryFn: fetchLearners, gcTime: LEARNERS_GC_MS, staleTime: OWN_STALE_MS, refetchOnWindowFocus: false, retry: false });
  const [dialog, setDialog] = useState<{ kind: "add" } | { kind: "edit"; learner: Learner } | { kind: "delete"; learner: Learner } | null>(null);
  const list = learners.data?.items ?? [];
  const groups = splitLearners(list);
  const add = (
    <Button type="button" className="min-h-11" disabled={!mayAddLearner(list)} onClick={() => setDialog({ kind: "add" })}>
      <PlusIcon aria-hidden />
      {t("add")}
    </Button>
  );

  return (
    <div className="flex flex-col gap-6" data-testid="my-children">
      <PageHeader icon={BabyIcon} title={t("title")} description={t("subtitle")} actions={list.length > 0 ? add : undefined} />
      {learners.isPending && !learners.isError ? <LoadingRows rows={3} /> : null}
      {learners.isError ? <ErrorNotice message={problemText(learners.error, t("loadFailed"))} onRetry={() => void learners.refetch()} /> : null}
      {learners.data && list.length === 0 ? (
        <EmptyNotice icon={BabyIcon} action={add}>
          {t("empty")}
        </EmptyNotice>
      ) : null}
      {learners.data && !mayAddLearner(list) ? <p className="text-sm text-muted-foreground">{t("limit", { max: LEARNERS_MAX })}</p> : null}

      {groups.linked.length > 0 ? (
        <LearnerGroup title={t("linked")} hint={t("linkedHint")} learners={groups.linked} onEdit={undefined} onDelete={undefined} />
      ) : null}
      {groups.own.length > 0 ? (
        <LearnerGroup title={t("own")} learners={groups.own} onEdit={(learner) => setDialog({ kind: "edit", learner })} onDelete={(learner) => setDialog({ kind: "delete", learner })} />
      ) : null}
      {groups.self.length > 0 ? (
        <LearnerGroup title={t("self")} learners={groups.self} onEdit={undefined} onDelete={(learner) => setDialog({ kind: "delete", learner })} />
      ) : null}

      {dialog?.kind === "add" ? <LearnerDialog {...(now ? { now } : {})} onClose={() => setDialog(null)} /> : null}
      {dialog?.kind === "edit" ? <LearnerDialog learner={dialog.learner} {...(now ? { now } : {})} onClose={() => setDialog(null)} /> : null}
      {dialog?.kind === "delete" ? <DeleteLearner learner={dialog.learner} onClose={() => setDialog(null)} /> : null}
    </div>
  );
}

function LearnerGroup({
  title,
  hint,
  learners,
  onEdit,
  onDelete,
}: {
  title: string;
  hint?: string;
  learners: readonly Learner[];
  onEdit: ((learner: Learner) => void) | undefined;
  onDelete: ((learner: Learner) => void) | undefined;
}) {
  return (
    <section aria-label={title} className="flex flex-col gap-3">
      <div>
        <h2 className="text-lg font-semibold">{title}</h2>
        {hint ? <p className="text-sm text-muted-foreground">{hint}</p> : null}
      </div>
      <ul className="grid gap-3 sm:grid-cols-2">
        {learners.map((learner) => (
          <li key={learner.id}>
            <LearnerCard learner={learner} onEdit={onEdit} onDelete={onDelete} />
          </li>
        ))}
      </ul>
    </section>
  );
}

export function LearnerCard({ learner, onEdit, onDelete }: { learner: Learner; onEdit: ((learner: Learner) => void) | undefined; onDelete: ((learner: Learner) => void) | undefined }) {
  const t = useTranslations("tutoring.learners");
  const locale = useLocale();
  const grade = learner.gradeLabel ?? (learner.grade ? localName(learner.grade.name, locale) : "");
  const born = learner.birthMonth && learner.birthYear ? `${monthName(learner.birthMonth, locale)} ${learner.birthYear}` : "";
  const name = learner.firstName ?? "";
  return (
    <Card data-testid="learner-card" data-kind={learner.kind}>
      <CardContent className="flex flex-col gap-3">
        <div className="flex items-start justify-between gap-2">
          <div className="min-w-0">
            <p className="text-lg font-bold break-words">{name}</p>
            <p className="text-sm text-muted-foreground">
              {[learner.ageYears !== undefined ? t("age", { years: learner.ageYears }) : "", grade, born].filter(Boolean).join(" · ")}
            </p>
          </div>
          {learner.kind === "LINKED" ? (
            <Badge variant="secondary" className="gap-1">
              <SchoolIcon aria-hidden />
              {t("fromSchool")}
            </Badge>
          ) : null}
        </div>
        {(onEdit && mayChangeLearner(learner)) || (onDelete && mayDeleteLearner(learner)) ? (
          <div className="flex flex-wrap gap-2">
            {onEdit && mayChangeLearner(learner) ? (
              <Button type="button" variant="outline" className="min-h-11" aria-label={t("editNamed", { name })} onClick={() => onEdit(learner)}>
                <PencilIcon aria-hidden />
                {t("edit")}
              </Button>
            ) : null}
            {onDelete && mayDeleteLearner(learner) ? (
              <Button type="button" variant="ghost" className="min-h-11" aria-label={t("deleteNamed", { name })} onClick={() => onDelete(learner)}>
                <Trash2Icon aria-hidden />
                {t("delete")}
              </Button>
            ) : null}
          </div>
        ) : null}
      </CardContent>
    </Card>
  );
}

function DeleteLearner({ learner, onClose }: { learner: Learner; onClose: () => void }) {
  const t = useTranslations("tutoring.learners");
  const problemText = useProblemText();
  const queryClient = useQueryClient();
  const remove = useMutation({
    gcTime: 0,
    mutationFn: () => deleteLearner(learner.id ?? ""),
    onSuccess: async () => {
      await queryClient.invalidateQueries({ queryKey: tgk.learners });
      onClose();
    },
  });
  return (
    <ConfirmDialog
      title={t("deleteTitle", { name: learner.firstName ?? "" })}
      description={t("deleteHint")}
      confirmLabel={t("delete")}
      pending={remove.isPending}
      error={remove.isError ? problemText(remove.error, t("deleteFailed")) : null}
      onConfirm={() => remove.mutate()}
      onClose={onClose}
    />
  );
}
