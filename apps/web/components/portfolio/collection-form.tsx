"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { ArrowDownIcon, ArrowUpIcon, FolderOpenIcon, XIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useRef, useState } from "react";
import { toast } from "sonner";
import { FormField } from "@/components/console/form-field";
import { EmptyNotice, ErrorNotice, LoadingRows, LoadMore } from "@/components/console/states";
import { SelectField } from "@/components/school/fields";
import { FormDialog } from "@/components/school/form-dialog";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Textarea } from "@/components/ui/textarea";
import { errorMessage } from "@/lib/console/errors";
import { newIdempotencyKey } from "@/lib/console/idempotency";
import {
  buildCollectionCreate,
  buildCollectionUpdate,
  chosenFrom,
  collectionProblems,
  collectionVisibilityChoices,
  COLLECTION_TYPES,
  formFromCollection,
  initialCollectionForm,
  MAX_COLLECTION_DESCRIPTION,
  MAX_COLLECTION_ITEMS,
  MAX_COLLECTION_TITLE,
  moveItem,
  toggleItem,
  type CollectionFormState,
  type CollectionProblem,
} from "@/lib/portfolio/collections";
import { submissionFingerprint } from "@/lib/portfolio/composer";
import {
  createCollection,
  fetchMyClasses,
  fetchStudentItems,
  PORTFOLIO_GC_MS,
  pfk,
  updateCollection,
  type PortfolioCollection,
  type PortfolioCollectionType,
  type PortfolioItem,
  type PortfolioVisibility,
} from "@/lib/portfolio/queries";
import { fetchSubjects, sk } from "@/lib/school/queries";
import { StatusBadge } from "./badges";
import { usePortfolioCapabilities, usePortfolioPages } from "./use-portfolio";

/**
 * The collection builder: a student gives the collection a name, picks pieces of their own work and puts them in order.
 * It creates a DRAFT (sending it to the teacher is a step on the collection's page) or changes a draft or a collection the
 * teacher sent back. The work offered is exactly what the API lists as the student's portfolio; nothing typed is lost when
 * the API refuses.
 */
export function CollectionFormDialog({
  schoolId,
  studentId,
  collection,
  onClose,
  onCreated,
}: {
  schoolId: string;
  /** The student whose work is offered (the signed-in student). */
  studentId: string;
  /** The collection to change; left out for a new one. */
  collection?: PortfolioCollection;
  onClose: () => void;
  onCreated?: (collection: PortfolioCollection) => void;
}) {
  const t = useTranslations("school.portfolio.collections.form");
  const tc = useTranslations("school.portfolio.collections");
  const tv = useTranslations("school.portfolio.visibility");
  const queryClient = useQueryClient();
  const [state, setState] = useState<CollectionFormState>(() => (collection ? formFromCollection(collection) : initialCollectionForm()));
  const [tried, setTried] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const key = useRef<{ fingerprint: string; key: string } | null>(null);
  const caps = usePortfolioCapabilities(schoolId);
  const subjects = useQuery({ queryKey: sk.subjects(schoolId), queryFn: () => fetchSubjects(schoolId), staleTime: 5 * 60_000 });
  const classes = useQuery({ queryKey: pfk.myClasses, queryFn: fetchMyClasses, staleTime: 60_000, gcTime: PORTFOLIO_GC_MS });
  const classOptions = (classes.data ?? []).filter((c) => c.schoolId === schoolId && c.role === "STUDENT" && c.status === "ACTIVE");
  const audiences = collectionVisibilityChoices(caps.data?.maxVisibility);
  if (!audiences.includes(state.visibility)) audiences.push(state.visibility);
  const problems = tried ? collectionProblems(state) : [];
  const problem = (name: CollectionProblem) => (problems.includes(name) ? t(`problems.${name}`) : null);
  const set = (patch: Partial<CollectionFormState>) => setState((before) => ({ ...before, ...patch }));

  const save = useMutation({
    gcTime: 0,
    mutationFn: () => {
      if (collection) return updateCollection(schoolId, collection.id, buildCollectionUpdate(collection, state));
      const body = buildCollectionCreate(state);
      const fingerprint = submissionFingerprint(body);
      if (key.current?.fingerprint !== fingerprint) key.current = { fingerprint, key: newIdempotencyKey() };
      return createCollection(schoolId, body, key.current.key);
    },
    onSuccess: async (saved) => {
      await queryClient.invalidateQueries({ queryKey: pfk.all });
      toast.success(t(collection ? "saved" : "created"));
      onClose();
      if (!collection) onCreated?.(saved);
    },
    onError: (caught) => setError(errorMessage(caught, t("failed"))),
  });

  return (
    <FormDialog
      title={t(collection ? "editTitle" : "newTitle")}
      description={t("help")}
      icon={FolderOpenIcon}
      submitLabel={t(collection ? "save" : "create")}
      pending={save.isPending}
      error={error}
      onSubmit={() => {
        setError(null);
        setTried(true);
        if (collectionProblems(state).length === 0) save.mutate();
      }}
      onClose={onClose}
      className="sm:max-w-xl"
    >
      <div className="flex flex-col gap-4" data-testid="portfolio-collection-form">
        <FormField label={t("name")} error={problem("titleRequired") ?? problem("titleTooLong")}>
          {(props) => (
            <Input {...props} value={state.title} maxLength={MAX_COLLECTION_TITLE} onChange={(e) => set({ title: e.target.value })} data-testid="portfolio-collection-title-input" />
          )}
        </FormField>
        <FormField label={t("description")} error={problem("descriptionTooLong")}>
          {(props) => <Textarea {...props} rows={3} value={state.description} maxLength={MAX_COLLECTION_DESCRIPTION} onChange={(e) => set({ description: e.target.value })} />}
        </FormField>
        <SelectField
          label={t("type")}
          value={state.collectionType}
          onChange={(value) => set({ collectionType: value as PortfolioCollectionType })}
          options={COLLECTION_TYPES.map((value) => ({ value, label: tc(`types.${value}`) }))}
        />
        {/* The API keeps a class or subject it is not given, so once set it can be changed but not cleared. */}
        {classOptions.length > 1 ? (
          <SelectField
            label={t("class")}
            value={state.classId}
            onChange={(classId) => set({ classId })}
            options={classOptions.map((c) => ({ value: c.id, label: c.name }))}
            noneLabel={collection?.classId ? undefined : t("noClass")}
          />
        ) : null}
        {subjects.data && subjects.data.length > 0 ? (
          <SelectField
            label={t("subject")}
            value={state.subjectId}
            onChange={(subjectId) => set({ subjectId })}
            options={subjects.data.filter((s) => s.active || s.id === state.subjectId).map((s) => ({ value: s.id, label: s.name }))}
            noneLabel={collection?.subjectId ? undefined : t("noSubject")}
          />
        ) : null}
        <SelectField
          label={t("audience")}
          value={state.visibility}
          onChange={(value) => set({ visibility: value as PortfolioVisibility })}
          options={audiences.map((value) => ({ value, label: tv(value) }))}
          hint={t("audienceHelp")}
        />

        <section aria-labelledby="portfolio-collection-chosen" className="flex flex-col gap-2">
          <h3 id="portfolio-collection-chosen" className="text-sm font-bold">
            {t("chosen", { count: state.items.length, max: MAX_COLLECTION_ITEMS })}
          </h3>
          {state.items.length === 0 ? (
            <p className="text-sm text-muted-foreground">{t("chosenEmpty")}</p>
          ) : (
            <ol className="flex flex-col gap-1.5">
              {state.items.map((item, index) => {
                const name = item.title || tc("untitled");
                return (
                  <li key={item.id} className="flex items-center gap-1 rounded-xl border p-2" data-testid="portfolio-collection-chosen-item">
                    <span className="min-w-0 flex-1 text-sm break-words">{name}</span>
                    <StatusBadge status={item.status} />
                    <Button type="button" variant="ghost" size="icon-sm" disabled={index === 0} aria-label={t("moveUp", { title: name })} onClick={() => set({ items: moveItem(state.items, index, -1) })}>
                      <ArrowUpIcon aria-hidden />
                    </Button>
                    <Button
                      type="button"
                      variant="ghost"
                      size="icon-sm"
                      disabled={index === state.items.length - 1}
                      aria-label={t("moveDown", { title: name })}
                      onClick={() => set({ items: moveItem(state.items, index, 1) })}
                    >
                      <ArrowDownIcon aria-hidden />
                    </Button>
                    <Button type="button" variant="ghost" size="icon-sm" aria-label={t("remove", { title: name })} onClick={() => set({ items: toggleItem(state.items, item) })}>
                      <XIcon aria-hidden />
                    </Button>
                  </li>
                );
              })}
            </ol>
          )}
          {problem("tooManyItems") ? (
            <p role="alert" className="text-sm font-medium text-destructive">
              {problem("tooManyItems")}
            </p>
          ) : null}
          <p className="text-sm text-muted-foreground">{t("familyHint")}</p>
        </section>

        <ItemPicker
          schoolId={schoolId}
          studentId={studentId}
          chosen={new Set(state.items.map((i) => i.id))}
          full={state.items.length >= MAX_COLLECTION_ITEMS}
          onToggle={(item) => setState((before) => ({ ...before, items: toggleItem(before.items, chosenFrom(item)) }))}
        />
      </div>
    </FormDialog>
  );
}

/** The student's own work, newest first, each with a checkbox. */
function ItemPicker({
  schoolId,
  studentId,
  chosen,
  full,
  onToggle,
}: {
  schoolId: string;
  studentId: string;
  chosen: ReadonlySet<string>;
  full: boolean;
  onToggle: (item: PortfolioItem) => void;
}) {
  const t = useTranslations("school.portfolio.collections.form");
  const tc = useTranslations("school.portfolio.collections");
  const { query, items } = usePortfolioPages(pfk.pickItems(schoolId, studentId), (cursor) => fetchStudentItems(schoolId, studentId, cursor));
  return (
    <fieldset className="flex flex-col gap-2">
      <legend className="mb-1 text-sm font-bold">{t("pick")}</legend>
      {query.isPending ? (
        <LoadingRows rows={2} />
      ) : query.isError ? (
        <ErrorNotice message={errorMessage(query.error, t("pickFailed"))} onRetry={() => void query.refetch()} />
      ) : items.length === 0 ? (
        <EmptyNotice>{t("pickEmpty")}</EmptyNotice>
      ) : (
        <ul className="flex max-h-64 flex-col gap-1.5 overflow-y-auto" data-testid="portfolio-collection-picker">
          {items.map((item) => (
            <li key={item.id}>
              <label className="flex min-h-11 cursor-pointer items-center gap-3 rounded-xl border p-2 text-sm hover:bg-accent/50">
                <input type="checkbox" className="size-5 shrink-0 accent-primary" checked={chosen.has(item.id)} disabled={full && !chosen.has(item.id)} onChange={() => onToggle(item)} />
                <span className="min-w-0 flex-1 break-words">{item.title?.trim() || tc("untitled")}</span>
                <StatusBadge status={item.status} />
              </label>
            </li>
          ))}
        </ul>
      )}
      <LoadMore hasMore={!!query.hasNextPage} loading={query.isFetchingNextPage} onClick={() => void query.fetchNextPage()} />
    </fieldset>
  );
}
