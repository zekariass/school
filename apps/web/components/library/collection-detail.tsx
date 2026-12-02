"use client";

import { useMutation, useQueryClient } from "@tanstack/react-query";
import { ArrowDownIcon, ArrowLeftIcon, ArrowUpIcon, FolderIcon, PencilIcon, PlusIcon, SearchIcon, Trash2Icon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { toast } from "sonner";
import { EmptyNotice, ErrorNotice, LoadMore, LoadingRows } from "@/components/console/states";
import { FormField } from "@/components/console/form-field";
import { NothingHere } from "@/components/moderation/nothing-here";
import { ConfirmDialog } from "@/components/school/confirm-dialog";
import { FormDialog } from "@/components/school/form-dialog";
import { pageContainerClass, PageHeader } from "@/components/school/page-header";
import { useSchool } from "@/components/school/school-context";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Link, useRouter } from "@/i18n/navigation";
import { errorMessage } from "@/lib/console/errors";
import { EMPTY_FILTERS } from "@/lib/library/filters";
import { libraryPath, resourcePath } from "@/lib/library/paths";
import { deleteCollection, lk, replaceCollectionItems } from "@/lib/library/queries";
import type { LibraryResource } from "@/lib/library/types";
import { collectionActions, COLLECTION_MAX, isNothingHere, moveItem } from "@/lib/library/view";
import { CollectionFormDialog } from "./collection-form";
import { VisibilityNote } from "./collections-view";
import { ResourceCard } from "./resource-card";
import { useCollection, useLibraryCapabilities, useResources } from "./use-library";
import { useNameLookup } from "./use-names";

/**
 * One collection: its resources in order, exactly those the API says the caller can read. The owner edits the collection,
 * adds and removes resources and moves them up and down, then saves the order (one `PUT` replaces the whole list).
 * Reordering has buttons, not only dragging, so the keyboard and a screen reader can do it.
 */
export function CollectionDetail({ collectionId }: { collectionId: string }) {
  const t = useTranslations("school.library.collection");
  const { school } = useSchool();
  const router = useRouter();
  const queryClient = useQueryClient();
  const caps = useLibraryCapabilities(school.id);
  const detail = useCollection(school.id, collectionId);
  const names = useNameLookup(school.id);
  const [draft, setDraft] = useState<LibraryResource[] | null>(null);
  const [editing, setEditing] = useState(false);
  const [adding, setAdding] = useState(false);
  const [deleting, setDeleting] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const save = useMutation({
    gcTime: 0,
    mutationFn: (ids: string[]) => replaceCollectionItems(school.id, collectionId, ids),
    onSuccess: async () => {
      toast.success(t("saved"));
      setDraft(null);
      await queryClient.invalidateQueries({ queryKey: lk.all });
    },
    onError: (caught) => setError(errorMessage(caught, t("saveFailed"))),
  });
  const remove = useMutation({
    gcTime: 0,
    mutationFn: () => deleteCollection(school.id, collectionId),
    onSuccess: async () => {
      toast.success(t("deleted"));
      await queryClient.invalidateQueries({ queryKey: lk.all });
      router.push(libraryPath(school.slug));
    },
    onError: (caught) => setError(errorMessage(caught, t("deleteFailed"))),
  });

  if (detail.isPending || caps.isPending) return <LoadingRows rows={4} />;
  if (detail.isError) {
    if (isNothingHere(detail.error)) return <NothingHere homeHref={libraryPath(school.slug)} />;
    return <ErrorNotice message={errorMessage(detail.error, t("failed"))} onRetry={() => void detail.refetch()} />;
  }

  const { collection, resources } = detail.data;
  const items = draft ?? resources;
  const dirty = draft !== null && draft.map((r) => r.id).join() !== resources.map((r) => r.id).join();
  const actions = collectionActions(collection, caps.data);
  const move = (index: number, delta: -1 | 1) => setDraft(moveItem(items, index, delta));

  return (
    <div className={pageContainerClass("wide")} data-testid="library-collection">
      <Link href={libraryPath(school.slug)} className="inline-flex min-h-11 w-fit items-center gap-1.5 text-sm font-medium text-primary underline-offset-2 hover:underline">
        <ArrowLeftIcon className="size-4" aria-hidden />
        {t("back")}
      </Link>
      <PageHeader
        icon={FolderIcon}
        title={collection.title}
        description={collection.description}
        actions={
          <>
            {actions.edit ? (
              <Button type="button" variant="outline" onClick={() => setEditing(true)} data-testid="library-collection-edit">
                <PencilIcon aria-hidden />
                {t("edit")}
              </Button>
            ) : null}
            {actions.delete ? (
              <Button type="button" variant="outline" onClick={() => setDeleting(true)} data-testid="library-collection-delete">
                <Trash2Icon aria-hidden />
                {t("delete")}
              </Button>
            ) : null}
          </>
        }
      />
      <p className="flex flex-wrap items-center gap-x-3 text-sm text-muted-foreground">
        <span>{t("count", { count: items.length })}</span>
        <VisibilityNote visibility={collection.visibility} />
      </p>

      {actions.edit ? (
        <div className="flex flex-wrap items-center gap-2">
          <Button type="button" variant="outline" onClick={() => setAdding(true)} disabled={items.length >= COLLECTION_MAX} data-testid="library-collection-add">
            <PlusIcon aria-hidden />
            {t("add")}
          </Button>
          {dirty ? (
            <>
              <Button type="button" onClick={() => save.mutate(items.map((r) => r.id))} disabled={save.isPending} data-testid="library-collection-save">
                {t("saveOrder")}
              </Button>
              <Button type="button" variant="ghost" onClick={() => setDraft(null)} disabled={save.isPending}>
                {t("discard")}
              </Button>
            </>
          ) : null}
        </div>
      ) : null}
      {error ? (
        <p role="alert" className="rounded-2xl bg-destructive/10 p-3 text-sm font-medium text-destructive">
          {error}
        </p>
      ) : null}

      {items.length === 0 ? (
        <EmptyNotice icon={FolderIcon}>{actions.edit ? t("emptyOwner") : t("empty")}</EmptyNotice>
      ) : (
        <ol className="flex flex-col gap-3" aria-label={t("listLabel")} data-testid="library-collection-items">
          {items.map((resource, index) => (
            <li key={resource.id} className="flex flex-col gap-2 sm:flex-row sm:items-stretch">
              <ul className="min-w-0 flex-1">
                <ResourceCard resource={resource} href={resourcePath(school.slug, resource.id)} names={names} />
              </ul>
              {actions.edit ? (
                <div className="flex shrink-0 gap-1 sm:flex-col">
                  <Button type="button" variant="outline" size="icon" aria-label={t("moveUp", { number: index + 1 })} disabled={index === 0} onClick={() => move(index, -1)}>
                    <ArrowUpIcon aria-hidden />
                  </Button>
                  <Button type="button" variant="outline" size="icon" aria-label={t("moveDown", { number: index + 1 })} disabled={index === items.length - 1} onClick={() => move(index, 1)}>
                    <ArrowDownIcon aria-hidden />
                  </Button>
                  <Button type="button" variant="outline" size="icon" aria-label={t("removeItem", { number: index + 1 })} onClick={() => setDraft(items.filter((r) => r.id !== resource.id))}>
                    <Trash2Icon aria-hidden />
                  </Button>
                </div>
              ) : null}
            </li>
          ))}
        </ol>
      )}

      {editing ? <CollectionFormDialog schoolId={school.id} collection={collection} onClose={() => setEditing(false)} /> : null}
      {adding ? (
        <PickResourcesDialog
          schoolId={school.id}
          chosenIds={new Set(items.map((r) => r.id))}
          onPick={(resource) => setDraft([...items, resource])}
          onClose={() => setAdding(false)}
        />
      ) : null}
      {deleting ? (
        <ConfirmDialog
          title={t("deleteTitle")}
          description={t("deleteBody")}
          confirmLabel={t("delete")}
          pending={remove.isPending}
          error={remove.isError ? errorMessage(remove.error, t("deleteFailed")) : null}
          onConfirm={() => remove.mutate()}
          onClose={() => setDeleting(false)}
        />
      ) : null}
    </div>
  );
}

/** Find published resources by title and add them to the collection (they are added to the list on screen; saving sends it). */
function PickResourcesDialog({
  schoolId,
  chosenIds,
  onPick,
  onClose,
}: {
  schoolId: string;
  chosenIds: ReadonlySet<string>;
  onPick: (resource: LibraryResource) => void;
  onClose: () => void;
}) {
  const t = useTranslations("school.library.collection");
  const [text, setText] = useState("");
  const { query, items } = useResources(schoolId, { ...EMPTY_FILTERS, q: text });
  return (
    <FormDialog title={t("pickTitle")} description={t("pickHelp")} icon={SearchIcon} submitLabel={t("pickDone")} onSubmit={onClose} onClose={onClose} className="sm:max-w-xl">
      <div className="flex flex-col gap-3" data-testid="library-pick">
        <FormField label={t("pickSearch")}>{(props) => <Input {...props} value={text} onChange={(e) => setText(e.target.value)} />}</FormField>
        {query.isPending ? (
          <LoadingRows rows={3} />
        ) : query.isError ? (
          <ErrorNotice message={errorMessage(query.error, t("pickFailed"))} onRetry={() => void query.refetch()} />
        ) : items.length === 0 ? (
          <p role="status" className="text-sm text-muted-foreground">
            {t("pickNone")}
          </p>
        ) : (
          <ul className="flex max-h-72 flex-col gap-1.5 overflow-y-auto">
            {items.map((resource) => (
              <li key={resource.id} className="flex items-center gap-2 rounded-xl border p-2.5">
                <span className="min-w-0 flex-1 truncate text-sm font-medium">{resource.title}</span>
                <Button type="button" variant="outline" size="sm" disabled={chosenIds.has(resource.id)} onClick={() => onPick(resource)}>
                  <PlusIcon aria-hidden />
                  {chosenIds.has(resource.id) ? t("pickAdded") : t("pickAdd")}
                </Button>
              </li>
            ))}
          </ul>
        )}
        <LoadMore hasMore={!!query.hasNextPage} loading={query.isFetchingNextPage} onClick={() => void query.fetchNextPage()} />
      </div>
    </FormDialog>
  );
}
