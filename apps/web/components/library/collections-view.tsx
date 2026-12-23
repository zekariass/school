"use client";

import { useMutation, useQueryClient } from "@tanstack/react-query";
import { FolderIcon, FolderPlusIcon, GlobeIcon, LockIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { toast } from "sonner";
import { EmptyNotice, ErrorNotice, LoadMore, LoadingRows } from "@/components/console/states";
import { useSchool } from "@/components/school/school-context";
import { Button } from "@/components/ui/button";
import { Dialog, DialogContent, DialogDescription, DialogHeader, DialogTitle } from "@/components/ui/dialog";
import { Link } from "@/i18n/navigation";
import { errorMessage } from "@/lib/console/errors";
import { collectionPath } from "@/lib/library/paths";
import { fetchCollection, lk, replaceCollectionItems } from "@/lib/library/queries";
import type { LibraryCollection } from "@/lib/library/types";
import { COLLECTION_MAX } from "@/lib/library/view";
import { CollectionFormDialog } from "./collection-form";
import { useCollections } from "./use-library";

/** The visibility of a collection in words and an icon. */
export function VisibilityNote({ visibility }: { visibility: LibraryCollection["visibility"] }) {
  const t = useTranslations("school.library.collectionForm");
  const Icon = visibility === "SCHOOL" ? GlobeIcon : LockIcon;
  return (
    <span className="inline-flex items-center gap-1 text-xs text-muted-foreground">
      <Icon className="size-3.5" aria-hidden />
      {visibility === "SCHOOL" ? t("school") : t("private")}
    </span>
  );
}

/** The collections tab: the caller's own collections and the school-visible ones, with a button to start one. */
export function CollectionsView({ canCreate }: { canCreate: boolean }) {
  const t = useTranslations("school.library.collections");
  const { school } = useSchool();
  const { query, items } = useCollections(school.id);
  const [creating, setCreating] = useState(false);

  return (
    <div className="flex flex-col gap-4" data-testid="library-collections">
      {canCreate ? (
        <div>
          <Button type="button" onClick={() => setCreating(true)} data-testid="library-collection-new">
            <FolderPlusIcon aria-hidden />
            {t("new")}
          </Button>
        </div>
      ) : null}
      {query.isPending ? (
        <LoadingRows rows={3} />
      ) : query.isError ? (
        <ErrorNotice message={errorMessage(query.error, t("failed"))} onRetry={() => void query.refetch()} />
      ) : items.length === 0 ? (
        <EmptyNotice icon={FolderIcon} action={canCreate ? <Button type="button" onClick={() => setCreating(true)}>{t("new")}</Button> : undefined}>
          {t("empty")}
        </EmptyNotice>
      ) : (
        <ul className="grid gap-3 sm:grid-cols-2" aria-label={t("listLabel")}>
          {items.map((collection) => (
            <li key={collection.id}>
              <Link
                href={collectionPath(school.slug, collection.id)}
                className="flex h-full flex-col gap-1.5 rounded-2xl border bg-card p-4 transition-colors hover:bg-accent/40 focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2 focus-visible:ring-offset-background focus-visible:outline-none"
                data-testid="library-collection-card"
              >
                <span className="flex items-center gap-2">
                  <FolderIcon className="size-5 shrink-0 text-brand" aria-hidden />
                  <span className="line-clamp-2 text-base font-bold break-words">{collection.title}</span>
                </span>
                {collection.description ? <span className="line-clamp-2 text-sm text-muted-foreground">{collection.description}</span> : null}
                <span className="mt-auto flex flex-wrap items-center gap-x-3 pt-1 text-xs text-muted-foreground">
                  <span>{t("count", { count: collection.resourceCount })}</span>
                  <VisibilityNote visibility={collection.visibility} />
                  {collection.mine ? <span className="font-semibold text-brand">{t("mine")}</span> : null}
                </span>
              </Link>
            </li>
          ))}
        </ul>
      )}
      <LoadMore hasMore={!!query.hasNextPage} loading={query.isFetchingNextPage} onClick={() => void query.fetchNextPage()} />
      {creating ? <CollectionFormDialog schoolId={school.id} onClose={() => setCreating(false)} /> : null}
    </div>
  );
}

/**
 * "Add to a collection": the caller's own collections; the resource is appended to the one chosen (the whole list is replaced,
 * so the collection is read first). A resource already in it is said so.
 */
export function AddToCollectionDialog({ schoolId, resourceId, onClose }: { schoolId: string; resourceId: string; onClose: () => void }) {
  const t = useTranslations("school.library.addToCollection");
  const tc = useTranslations("common");
  const queryClient = useQueryClient();
  const { query, items } = useCollections(schoolId);
  const mine = items.filter((c) => c.mine);
  const [error, setError] = useState<string | null>(null);
  const [creating, setCreating] = useState(false);

  const add = useMutation({
    gcTime: 0,
    mutationFn: async (collectionId: string) => {
      const detail = await fetchCollection(schoolId, collectionId);
      const ids = detail.resources.map((r) => r.id);
      if (ids.includes(resourceId)) return "already" as const;
      if (ids.length >= COLLECTION_MAX) throw new Error("full");
      await replaceCollectionItems(schoolId, collectionId, [...ids, resourceId]);
      return "added" as const;
    },
    onSuccess: async (result) => {
      toast.success(t(result));
      await queryClient.invalidateQueries({ queryKey: lk.all });
      onClose();
    },
    onError: (caught) => setError(caught instanceof Error && caught.message === "full" ? t("full", { max: COLLECTION_MAX }) : errorMessage(caught, t("failed"))),
  });

  if (creating) return <CollectionFormDialog schoolId={schoolId} onClose={() => setCreating(false)} onDone={(created) => add.mutate(created.id)} />;

  return (
    <Dialog open onOpenChange={(open) => !open && !add.isPending && onClose()}>
      <DialogContent className="max-h-[90dvh] overflow-y-auto">
        <DialogHeader>
          <DialogTitle>{t("title")}</DialogTitle>
          <DialogDescription>{t("help")}</DialogDescription>
        </DialogHeader>
        {query.isPending ? (
          <LoadingRows rows={2} />
        ) : query.isError ? (
          <ErrorNotice message={errorMessage(query.error, t("failed"))} onRetry={() => void query.refetch()} />
        ) : mine.length === 0 ? (
          <p role="status" className="text-sm text-muted-foreground">
            {t("none")}
          </p>
        ) : (
          <ul className="flex flex-col gap-2" data-testid="library-add-collections">
            {mine.map((collection) => (
              <li key={collection.id}>
                <Button type="button" variant="outline" className="h-auto min-h-11 w-full justify-start gap-2 py-2 text-start" disabled={add.isPending} onClick={() => add.mutate(collection.id)}>
                  <FolderIcon aria-hidden />
                  <span className="min-w-0 flex-1 truncate">{collection.title}</span>
                </Button>
              </li>
            ))}
          </ul>
        )}
        {error ? (
          <p role="alert" className="rounded-2xl bg-destructive/10 p-3 text-sm font-medium text-destructive">
            {error}
          </p>
        ) : null}
        <div className="flex flex-wrap justify-between gap-2">
          <Button type="button" variant="ghost" onClick={() => setCreating(true)} disabled={add.isPending}>
            <FolderPlusIcon aria-hidden />
            {t("new")}
          </Button>
          <Button type="button" variant="outline" onClick={onClose} disabled={add.isPending}>
            {tc("close")}
          </Button>
        </div>
      </DialogContent>
    </Dialog>
  );
}
