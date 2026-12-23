"use client";

import { useMutation, useQueryClient } from "@tanstack/react-query";
import {
  ArchiveIcon,
  ArrowLeftIcon,
  BanIcon,
  FlagIcon,
  FolderPlusIcon,
  LibraryBigIcon,
  PencilIcon,
  RotateCcwIcon,
  SendIcon,
  ShareIcon,
  Trash2Icon,
  Undo2Icon,
} from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useState } from "react";
import { toast } from "sonner";
import { languageLabel } from "@school/i18n/locales";
import { useFormatInstant } from "@/components/calendar-preference";
import { ErrorNotice, LoadingRows } from "@/components/console/states";
import { NothingHere } from "@/components/moderation/nothing-here";
import { ReportDialog } from "@/components/moderation/report-dialog";
import { ConfirmDialog } from "@/components/school/confirm-dialog";
import { pageContainerClass, PageHeader } from "@/components/school/page-header";
import { useSchool } from "@/components/school/school-context";
import { Button } from "@/components/ui/button";
import { Link, useRouter } from "@/i18n/navigation";
import { errorMessage } from "@/lib/console/errors";
import { libraryPath } from "@/lib/library/paths";
import { deleteResource, lk, moveResource, type StatusMove } from "@/lib/library/queries";
import type { LibraryResource } from "@/lib/library/types";
import { isFeatureOff, isNothingHere, resourceActions } from "@/lib/library/view";
import { AccessDialog } from "./access-dialog";
import { LicenseBadge, StatusBadge, useTypeLabel } from "./badges";
import { AddToCollectionDialog } from "./collections-view";
import { ObjectiveList } from "./objectives";
import { ResourceFormDialog } from "./resource-form";
import { ResourceViewer } from "./resource-viewer";
import { FeatureOffNotice } from "./states";
import { PublishDialog, TakedownDialog } from "./status-dialogs";
import { useLibraryCapabilities, useResource } from "./use-library";
import { useNameLookup } from "./use-names";

/**
 * One resource: how to read it (the viewer), who made it and under which licence, and the buttons the API's `capabilities`
 * allow. Nothing on this page is put in the address bar, the tab title, storage or a log; the page title is the fixed word
 * "Library".
 */
export function ResourceDetail({ resourceId }: { resourceId: string }) {
  const { school } = useSchool();
  const query = useResource(school.id, resourceId);
  const caps = useLibraryCapabilities(school.id);
  if (query.isPending || caps.isPending) return <LoadingRows rows={4} />;
  if (query.isError) {
    if (isFeatureOff(query.error)) return <FeatureOffNotice />;
    if (isNothingHere(query.error)) return <NothingHere homeHref={libraryPath(school.slug)} />;
    return <ResourceFailed error={query.error} onRetry={() => void query.refetch()} />;
  }
  if (caps.isError) return <ResourceFailed error={caps.error} onRetry={() => void caps.refetch()} />;
  return <ResourceBody resource={query.data} capabilities={caps.data} />;
}

function ResourceFailed({ error, onRetry }: { error: unknown; onRetry: () => void }) {
  const t = useTranslations("school.library.resource");
  return <ErrorNotice message={errorMessage(error, t("failed"))} onRetry={onRetry} />;
}

type Dialog = "edit" | "publish" | "takedown" | "access" | "delete" | "collection" | "report" | null;

function ResourceBody({ resource, capabilities }: { resource: LibraryResource; capabilities: NonNullable<ReturnType<typeof useLibraryCapabilities>["data"]> }) {
  const t = useTranslations("school.library.resource");
  const tm = useTranslations("school.library.meta");
  const locale = useLocale();
  const { school } = useSchool();
  const router = useRouter();
  const queryClient = useQueryClient();
  const format = useFormatInstant(school.timezone);
  const typeLabel = useTypeLabel();
  const names = useNameLookup(school.id);
  const [dialog, setDialog] = useState<Dialog>(null);
  const [error, setError] = useState<string | null>(null);
  const actions = resourceActions(resource, capabilities);

  const move = useMutation({
    gcTime: 0,
    mutationFn: (kind: StatusMove) => moveResource(school.id, resource.id, kind),
    onSuccess: async (_saved, kind) => {
      toast.success(t(`moved.${kind}`));
      await queryClient.invalidateQueries({ queryKey: lk.all });
    },
    onError: (caught) => setError(errorMessage(caught, t("moveFailed"))),
  });
  const remove = useMutation({
    gcTime: 0,
    mutationFn: () => deleteResource(school.id, resource.id),
    onSuccess: async () => {
      toast.success(t("deleted"));
      await queryClient.invalidateQueries({ queryKey: lk.all });
      router.push(libraryPath(school.slug));
    },
  });

  const facts: [string, string][] = [
    [tm("type"), typeLabel(resource.resourceType)],
    [tm("grade"), names.grade(resource.gradeLevelId)],
    [tm("subject"), names.subject(resource.subjectId)],
    [tm("category"), names.category(resource.categoryId)],
    [tm("language"), resource.languageCode ? languageLabel(resource.languageCode, locale) : ""],
    [tm("author"), resource.authorName ?? ""],
    [tm("publisher"), resource.publisher ?? ""],
    [tm("isbn"), resource.isbn ?? ""],
    [tm("owner"), resource.ownerType === "SCHOOL" ? tm("ownerSchool") : tm("ownerTeacher")],
    [tm("published"), resource.publishedAt ? format(resource.publishedAt) : ""],
  ];

  return (
    <div className={pageContainerClass("narrow")} data-testid="library-resource" data-status={resource.status}>
      <Link href={libraryPath(school.slug)} className="inline-flex min-h-11 w-fit items-center gap-1.5 text-sm font-medium text-brand underline-offset-2 hover:underline">
        <ArrowLeftIcon className="size-4" aria-hidden />
        {t("back")}
      </Link>
      <PageHeader icon={LibraryBigIcon} title={resource.title} />
      <div className="flex flex-wrap items-center gap-2">
        <StatusBadge status={resource.status} />
        <LicenseBadge code={resource.licenseType} />
      </div>

      {resource.heldByModeration ? (
        <p role="status" className="rounded-2xl border border-warning/60 bg-warning/15 p-3 text-sm" data-testid="library-held">
          {t("held")}
        </p>
      ) : null}
      {resource.status === "TAKEN_DOWN" ? (
        <div role="status" className="rounded-2xl border border-destructive/50 bg-destructive/10 p-3 text-sm" data-testid="library-takendown">
          <p className="font-semibold">{t("takenDown")}</p>
          {resource.takedownReason ? <p className="mt-1 whitespace-pre-wrap [overflow-wrap:anywhere]">{resource.takedownReason}</p> : null}
        </div>
      ) : null}

      <div className="flex flex-wrap items-center gap-2" data-testid="library-actions">
        {actions.edit ? (
          <Button type="button" variant="outline" onClick={() => setDialog("edit")} data-testid="library-edit">
            <PencilIcon aria-hidden />
            {t("edit")}
          </Button>
        ) : null}
        {actions.publish ? (
          <Button type="button" onClick={() => setDialog("publish")} data-testid="library-publish-button">
            <SendIcon aria-hidden />
            {t("publish")}
          </Button>
        ) : null}
        {actions.access ? (
          <Button type="button" variant="outline" onClick={() => setDialog("access")} data-testid="library-access-button">
            <ShareIcon aria-hidden />
            {t("access")}
          </Button>
        ) : null}
        {actions.unpublish ? (
          <Button type="button" variant="outline" disabled={move.isPending} onClick={() => move.mutate("unpublish")} data-testid="library-unpublish">
            <Undo2Icon aria-hidden />
            {t("unpublish")}
          </Button>
        ) : null}
        {actions.archive ? (
          <Button type="button" variant="outline" disabled={move.isPending} onClick={() => move.mutate("archive")} data-testid="library-archive">
            <ArchiveIcon aria-hidden />
            {t("archive")}
          </Button>
        ) : null}
        {actions.reinstate ? (
          <Button type="button" variant="outline" disabled={move.isPending} onClick={() => move.mutate("reinstate")} data-testid="library-reinstate">
            <RotateCcwIcon aria-hidden />
            {t("reinstate")}
          </Button>
        ) : null}
        {actions.takeDown ? (
          <Button type="button" variant="outline" onClick={() => setDialog("takedown")} data-testid="library-takedown">
            <BanIcon aria-hidden />
            {t("takeDown")}
          </Button>
        ) : null}
        {capabilities.canContribute && resource.status === "PUBLISHED" ? (
          <Button type="button" variant="outline" onClick={() => setDialog("collection")} data-testid="library-add-to-collection">
            <FolderPlusIcon aria-hidden />
            {t("addToCollection")}
          </Button>
        ) : null}
        {actions.delete ? (
          <Button type="button" variant="outline" onClick={() => setDialog("delete")} data-testid="library-delete">
            <Trash2Icon aria-hidden />
            {t("delete")}
          </Button>
        ) : null}
        {actions.report ? (
          <Button type="button" variant="ghost" className="w-fit" onClick={() => setDialog("report")} data-testid="library-report">
            <FlagIcon aria-hidden />
            {t("report")}
          </Button>
        ) : null}
      </div>
      {error ? (
        <p role="alert" className="rounded-2xl bg-destructive/10 p-3 text-sm font-medium text-destructive">
          {error}
        </p>
      ) : null}

      <ResourceViewer resource={resource} canManage={capabilities.canManage} />

      {resource.description ? (
        <p dir="auto" className="text-base leading-relaxed whitespace-pre-wrap [overflow-wrap:anywhere]" data-testid="library-description-text">
          {resource.description}
        </p>
      ) : null}

      <section aria-labelledby="library-about-title" className="flex flex-col gap-2">
        <h2 id="library-about-title" className="text-lg font-bold">
          {t("about")}
        </h2>
        <dl className="grid gap-x-6 gap-y-2 text-sm sm:grid-cols-2" data-testid="library-facts">
          {facts
            .filter(([, value]) => value)
            .map(([label, value]) => (
              <div key={label} className="flex flex-col">
                <dt className="text-muted-foreground">{label}</dt>
                <dd className="font-medium [overflow-wrap:anywhere]">{value}</dd>
              </div>
            ))}
        </dl>
        {resource.licenseDetails ? <p className="text-sm text-muted-foreground [overflow-wrap:anywhere]">{resource.licenseDetails}</p> : null}
        <p className="text-sm text-muted-foreground" data-testid="library-rights-note">
          {resource.rightsConfirmed ? t("rightsConfirmed") : t("rightsMissing")}
        </p>
      </section>

      <ObjectiveList schoolId={school.id} resourceId={resource.id} canEdit={actions.objectives} />

      {dialog === "edit" ? <ResourceFormDialog schoolId={school.id} capabilities={capabilities} mode={{ kind: "edit", resource }} onClose={() => setDialog(null)} /> : null}
      {dialog === "publish" ? <PublishDialog schoolId={school.id} resource={resource} onClose={() => setDialog(null)} /> : null}
      {dialog === "takedown" ? <TakedownDialog schoolId={school.id} resource={resource} onClose={() => setDialog(null)} /> : null}
      {dialog === "access" ? <AccessDialog schoolId={school.id} resourceId={resource.id} capabilities={capabilities} onClose={() => setDialog(null)} /> : null}
      {dialog === "collection" ? <AddToCollectionDialog schoolId={school.id} resourceId={resource.id} onClose={() => setDialog(null)} /> : null}
      {dialog === "report" ? <ReportDialog target={{ type: "LIBRARY_RESOURCE", id: resource.id }} onClose={() => setDialog(null)} /> : null}
      {dialog === "delete" ? (
        <ConfirmDialog
          title={t("deleteTitle")}
          description={t("deleteBody")}
          confirmLabel={t("delete")}
          pending={remove.isPending}
          error={remove.isError ? errorMessage(remove.error, t("deleteFailed")) : null}
          onConfirm={() => remove.mutate()}
          onClose={() => setDialog(null)}
        />
      ) : null}
    </div>
  );
}
