"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { ArrowLeftIcon, Loader2Icon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { toast } from "sonner";
import { useFormatInstant } from "@/components/calendar-preference";
import { EmptyNotice, LoadingRows } from "@/components/console/states";
import { ConfirmDialog } from "@/components/school/confirm-dialog";
import { useSchool } from "@/components/school/school-context";
import { StudentAvatar } from "@/components/school/student-avatar";
import { Button } from "@/components/ui/button";
import { useRouter } from "@/i18n/navigation";
import { errorMessage } from "@/lib/console/errors";
import { asksCollectionHistory, collectionActions, hasCollectionAction } from "@/lib/portfolio/collections";
import { itemPath, workspaceItemPath, workspacePortfolioPath } from "@/lib/portfolio/paths";
import {
  archiveCollection,
  deleteCollection,
  fetchCollection,
  PORTFOLIO_GC_MS,
  pfk,
  reopenCollection,
  submitCollection,
  unarchiveCollection,
  type PortfolioCollection,
} from "@/lib/portfolio/queries";
import { isCapped } from "@/lib/portfolio/view";
import { fetchSubjects, sk } from "@/lib/school/queries";
import { StatusBadge, VisibilityBadge } from "./badges";
import { CollectionFormDialog } from "./collection-form";
import { CollectionReviewDialog } from "./collection-review-dialog";
import { CollectionHistoryPanel } from "./history-panel";
import { ItemCard } from "./item-card";

/**
 * One collection with the pieces the viewer may see in it (the API lists them, each as the item itself would be shown)
 * and everything the API allows the viewer to do. `selfStudentId` is set when the viewer is a student of this school;
 * `workspaceSlug` keeps the item links inside the school workspace.
 */
export function CollectionDetail({
  schoolId,
  collectionId,
  selfStudentId,
  workspaceSlug,
  fallbackHref = "/",
}: {
  schoolId: string;
  collectionId: string;
  selfStudentId?: string;
  workspaceSlug?: string;
  /** Where "Back" goes when the page was opened directly (a notification, a bookmark). */
  fallbackHref?: string;
}) {
  const t = useTranslations("school.portfolio.collections.detail");
  const router = useRouter();
  const collection = useQuery({
    queryKey: pfk.collection(schoolId, collectionId),
    queryFn: () => fetchCollection(schoolId, collectionId),
    staleTime: 10_000,
    gcTime: PORTFOLIO_GC_MS,
    retry: false,
  });

  return (
    <div className="mx-auto flex w-full max-w-3xl flex-col gap-6" data-testid="portfolio-collection">
      <Button type="button" variant="ghost" className="self-start" onClick={() => (window.history.length > 1 ? router.back() : router.push(fallbackHref))}>
        <ArrowLeftIcon className="rtl:rotate-180" aria-hidden />
        {t("back")}
      </Button>
      {collection.isPending ? (
        <LoadingRows rows={4} />
      ) : collection.isError ? (
        <EmptyNotice>{errorMessage(collection.error, t("gone"))}</EmptyNotice>
      ) : (
        <CollectionBody collection={collection.data} selfStudentId={selfStudentId} workspaceSlug={workspaceSlug} />
      )}
    </div>
  );
}

/** The collection page inside a school workspace: the school comes from the workspace, the collection from the path. */
export function WorkspaceCollection({ collectionId }: { collectionId: string }) {
  const { school } = useSchool();
  return <CollectionDetail schoolId={school.id} collectionId={collectionId} workspaceSlug={school.slug} fallbackHref={workspacePortfolioPath(school.slug)} />;
}

export function CollectionBody({ collection, selfStudentId, workspaceSlug }: { collection: PortfolioCollection; selfStudentId?: string; workspaceSlug?: string }) {
  const t = useTranslations("school.portfolio.collections.detail");
  const tc = useTranslations("school.portfolio.collections");
  const ti = useTranslations("school.portfolio.item");
  const tv = useTranslations("school.portfolio.visibility");
  const formatInstant = useFormatInstant();
  const schoolId = collection.schoolId;
  const own = collection.student.studentId === selfStudentId;
  const name = collection.student.displayName;
  const subjects = useQuery({
    queryKey: sk.subjects(schoolId),
    queryFn: () => fetchSubjects(schoolId),
    staleTime: 5 * 60_000,
    enabled: !!collection.subjectId && asksCollectionHistory(collection, selfStudentId),
  });
  const subject = collection.subjectId ? subjects.data?.find((s) => s.id === collection.subjectId)?.name : undefined;
  const items = collection.items ?? [];
  const note = collection.reviewNote && (collection.status === "CHANGES_REQUESTED" || collection.status === "REJECTED" || collection.status === "APPROVED");

  return (
    <>
      <header className="flex flex-col gap-3">
        <div className="flex flex-wrap items-center gap-2">
          <StatusBadge status={collection.status} />
          <VisibilityBadge visibility={collection.effectiveVisibility} />
        </div>
        <h1 className="text-3xl font-bold break-words" data-testid="portfolio-collection-title">
          {collection.title?.trim() || tc("untitled")}
        </h1>
        <div className="flex flex-wrap items-center gap-x-4 gap-y-1 text-sm text-muted-foreground">
          {name ? (
            <span className="flex items-center gap-2">
              <StudentAvatar id={collection.student.studentId} name={name} mediaId={collection.student.avatar?.id} config={collection.student.avatarConfig} size={24} />
              {name}
            </span>
          ) : null}
          <span>{tc(`types.${collection.collectionType}`)}</span>
          {subject ? <span>{subject}</span> : null}
        </div>
        {isCapped(collection) ? (
          <p className="text-sm text-muted-foreground">{ti("capped", { chosen: tv(collection.visibility), shown: tv(collection.effectiveVisibility) })}</p>
        ) : null}
      </header>

      {note ? (
        <section aria-labelledby="portfolio-collection-note" className="flex flex-col gap-1 rounded-xl border border-warning/50 bg-warning/10 p-4 text-sm">
          <h2 id="portfolio-collection-note" className="font-bold">
            {ti(`note.${collection.status as "CHANGES_REQUESTED" | "REJECTED" | "APPROVED"}`)}
          </h2>
          <p className="break-words whitespace-pre-wrap">{collection.reviewNote}</p>
          {collection.reviewedAt ? <p className="text-xs text-muted-foreground">{formatInstant(collection.reviewedAt)}</p> : null}
        </section>
      ) : null}

      <CollectionActionBar collection={collection} />

      {collection.description ? <p className="break-words whitespace-pre-wrap">{collection.description}</p> : null}

      <section aria-labelledby="portfolio-collection-items" className="flex flex-col gap-3">
        <h2 id="portfolio-collection-items" className="text-lg font-bold">
          {t("items")}
        </h2>
        {hasCollectionAction(collection) || own ? <p className="text-sm text-muted-foreground">{t("itemsHelp")}</p> : null}
        {items.length === 0 ? (
          <EmptyNotice>{t("noItems")}</EmptyNotice>
        ) : (
          <ul className="grid gap-3 md:grid-cols-2">
            {items.map((item) => (
              <ItemCard key={item.id} item={item} href={workspaceSlug ? workspaceItemPath(workspaceSlug, item.id) : itemPath(schoolId, item.id)} />
            ))}
          </ul>
        )}
      </section>

      {asksCollectionHistory(collection, selfStudentId) ? <CollectionHistoryPanel schoolId={schoolId} collectionId={collection.id} /> : null}
    </>
  );
}

type Move = "submit" | "unarchive";
type Confirm = "reopen" | "archive" | "delete";

function CollectionActionBar({ collection }: { collection: PortfolioCollection }) {
  const t = useTranslations("school.portfolio.collections.actions");
  const queryClient = useQueryClient();
  const actions = collectionActions(collection);
  const schoolId = collection.schoolId;
  const [editing, setEditing] = useState(false);
  const [reviewing, setReviewing] = useState(false);
  const [confirm, setConfirm] = useState<Confirm | null>(null);
  const [failure, setFailure] = useState<string | null>(null);

  const run = useMutation({
    gcTime: 0,
    mutationFn: (move: Move) => (move === "submit" ? submitCollection(schoolId, collection.id) : unarchiveCollection(schoolId, collection.id)),
    onSuccess: async (_saved, move) => {
      await queryClient.invalidateQueries({ queryKey: pfk.all });
      toast.success(t(`done.${move}`));
    },
    onError: (caught) => setFailure(errorMessage(caught, t("failed"))),
  });
  const go = (move: Move) => {
    setFailure(null);
    run.mutate(move);
  };

  if (!hasCollectionAction(collection)) return null;
  return (
    <div className="flex flex-col gap-3">
      <div className="flex flex-wrap gap-2" role="group" aria-label={t("label")} data-testid="portfolio-collection-actions">
        {actions.review ? (
          <Button type="button" onClick={() => setReviewing(true)} data-testid="portfolio-collection-action-review">
            {t("review")}
          </Button>
        ) : null}
        {actions.edit ? (
          <Button type="button" variant="outline" onClick={() => setEditing(true)} data-testid="portfolio-collection-action-edit">
            {t("edit")}
          </Button>
        ) : null}
        {actions.submit ? (
          <Button type="button" onClick={() => go("submit")} disabled={run.isPending} data-testid="portfolio-collection-action-submit">
            {run.isPending && run.variables === "submit" ? <Loader2Icon className="size-4 animate-spin" aria-hidden /> : null}
            {actions.resubmit ? t("resubmit") : t("submit")}
          </Button>
        ) : null}
        {actions.reopen ? (
          <Button type="button" variant="outline" onClick={() => setConfirm("reopen")} data-testid="portfolio-collection-action-reopen">
            {t("reopen")}
          </Button>
        ) : null}
        {actions.archive ? (
          <Button type="button" variant="outline" onClick={() => setConfirm("archive")} data-testid="portfolio-collection-action-archive">
            {t("archive")}
          </Button>
        ) : null}
        {actions.unarchive ? (
          <Button type="button" variant="outline" onClick={() => go("unarchive")} disabled={run.isPending} data-testid="portfolio-collection-action-unarchive">
            {t("unarchive")}
          </Button>
        ) : null}
        {actions.delete ? (
          <Button type="button" variant="ghost" onClick={() => setConfirm("delete")} data-testid="portfolio-collection-action-delete">
            {t("delete")}
          </Button>
        ) : null}
      </div>
      {failure ? (
        <p role="alert" className="rounded-xl bg-destructive/10 p-3 text-sm font-medium text-destructive" data-testid="portfolio-collection-action-error">
          {failure}
        </p>
      ) : null}
      {editing ? <CollectionFormDialog schoolId={schoolId} studentId={collection.student.studentId} collection={collection} onClose={() => setEditing(false)} /> : null}
      {reviewing ? <CollectionReviewDialog schoolId={schoolId} collection={collection} onClose={() => setReviewing(false)} /> : null}
      {confirm ? <ConfirmCollectionDialog collection={collection} kind={confirm} onClose={() => setConfirm(null)} /> : null}
    </div>
  );
}

function ConfirmCollectionDialog({ collection, kind, onClose }: { collection: PortfolioCollection; kind: Confirm; onClose: () => void }) {
  const t = useTranslations("school.portfolio.collections.actions");
  const router = useRouter();
  const queryClient = useQueryClient();
  const run = useMutation({
    gcTime: 0,
    mutationFn: async () => {
      if (kind === "delete") await deleteCollection(collection.schoolId, collection.id);
      else if (kind === "archive") await archiveCollection(collection.schoolId, collection.id);
      else await reopenCollection(collection.schoolId, collection.id);
    },
    onSuccess: async () => {
      await queryClient.invalidateQueries({ queryKey: pfk.all });
      toast.success(t(`done.${kind}`));
      onClose();
      if (kind === "delete") router.back();
    },
  });
  return (
    <ConfirmDialog
      title={t(`confirm.${kind}.title`)}
      description={t(`confirm.${kind}.body`)}
      confirmLabel={t(kind)}
      destructive={kind === "delete"}
      pending={run.isPending}
      error={run.isError ? errorMessage(run.error, t("failed")) : null}
      onConfirm={() => run.mutate()}
      onClose={onClose}
    />
  );
}
