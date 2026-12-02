"use client";

import { FolderIcon, LibraryBigIcon, PlusIcon, SearchIcon, TagsIcon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useState } from "react";
import { languageLabel } from "@school/i18n/locales";
import { FormField } from "@/components/console/form-field";
import { EmptyNotice, ErrorNotice, LoadMore, LoadingRows } from "@/components/console/states";
import { CheckboxField, SelectField } from "@/components/school/fields";
import { pageContainerClass, PageHeader } from "@/components/school/page-header";
import { useSchool } from "@/components/school/school-context";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs";
import { useRouter } from "@/i18n/navigation";
import { errorMessage } from "@/lib/console/errors";
import { activeFilterCount, EMPTY_FILTERS, isUnfiltered, SEARCH_MAX, searchTextOf, SEARCH_MIN, type BrowseFilters } from "@/lib/library/filters";
import { resourcePath } from "@/lib/library/paths";
import { LIST_STATUSES } from "@/lib/library/types";
import { categoryOptions, isFeatureOff, KNOWN_TYPES } from "@/lib/library/view";
import { useDebounced } from "@/lib/school/use-debounced";
import { CategoriesDialog } from "./categories-dialog";
import { CollectionsView } from "./collections-view";
import { ObjectiveFilter } from "./objectives";
import { ResourceFormDialog } from "./resource-form";
import { ResourceCard } from "./resource-card";
import { FeatureOffNotice } from "./states";
import { useCategories, useGrades, useLibraryCapabilities, useResources, useSubjects } from "./use-library";
import { useNameLookup } from "./use-names";

type Tab = "resources" | "collections";

/**
 * The library of a school: browse and search the resources the API says the person may read (by grade, subject, category,
 * type, language, curriculum objective and title), and the collections. Filters and the search text live in this component's
 * memory: they are never put in the address bar. Buttons follow `GET .../library/capabilities`; a school that has not turned
 * the library on answers 403 and the page says so.
 */
export function LibraryView() {
  const t = useTranslations("school.library");
  const { school } = useSchool();
  const caps = useLibraryCapabilities(school.id);
  const router = useRouter();
  const [tab, setTab] = useState<Tab>("resources");
  const [creating, setCreating] = useState(false);
  const [managing, setManaging] = useState(false);

  if (caps.isPending) return <LoadingRows rows={4} />;
  if (caps.isError) return isFeatureOff(caps.error) ? <FeatureOffNotice /> : <ErrorNotice message={errorMessage(caps.error, t("failed"))} onRetry={() => void caps.refetch()} />;
  const capabilities = caps.data;

  return (
    <div className={pageContainerClass("wide")} data-testid="library-page">
      <PageHeader
        icon={LibraryBigIcon}
        title={t("title")}
        description={t("subtitle")}
        actions={
          <>
            {capabilities.canManage ? (
              <Button type="button" variant="outline" onClick={() => setManaging(true)} data-testid="library-manage-categories">
                <TagsIcon aria-hidden />
                {t("manageCategories")}
              </Button>
            ) : null}
            {capabilities.canContribute ? (
              <Button type="button" onClick={() => setCreating(true)} data-testid="library-new">
                <PlusIcon aria-hidden />
                {t("new")}
              </Button>
            ) : null}
          </>
        }
      />
      <Tabs value={tab} onValueChange={(value) => setTab(value === "collections" ? "collections" : "resources")}>
        <TabsList variant="line" className="h-auto w-full justify-start overflow-x-auto" aria-label={t("tabs.label")}>
          <TabsTrigger value="resources" className={TAB_CLASS} data-testid="library-tab-resources">
            <LibraryBigIcon aria-hidden />
            {t("tabs.resources")}
          </TabsTrigger>
          <TabsTrigger value="collections" className={TAB_CLASS} data-testid="library-tab-collections">
            <FolderIcon aria-hidden />
            {t("tabs.collections")}
          </TabsTrigger>
        </TabsList>
        <TabsContent value="resources" className="pt-4">
          <Browse canContribute={capabilities.canContribute} canManage={capabilities.canManage} resourceTypes={capabilities.resourceTypes} />
        </TabsContent>
        <TabsContent value="collections" className="pt-4">
          <CollectionsView canCreate={capabilities.canContribute} />
        </TabsContent>
      </Tabs>
      {creating ? <ResourceFormDialog schoolId={school.id} capabilities={capabilities} mode={{ kind: "create" }} onClose={() => setCreating(false)} onDone={(created) => router.push(resourcePath(school.slug, created.id))} /> : null}
      {managing ? <CategoriesDialog onClose={() => setManaging(false)} /> : null}
    </div>
  );
}

const TAB_CLASS =
  "h-12 min-h-11 flex-none gap-2 rounded-none px-3.5 text-sm font-semibold data-[state=active]:text-primary md:text-base group-data-[variant=line]/tabs-list:after:bottom-0 group-data-[variant=line]/tabs-list:after:h-[3px] group-data-[variant=line]/tabs-list:after:rounded-full group-data-[variant=line]/tabs-list:after:bg-primary";

function Browse({ canContribute, canManage, resourceTypes }: { canContribute: boolean; canManage: boolean; resourceTypes: readonly string[] }) {
  const t = useTranslations("school.library");
  const tt = useTranslations("school.library.types");
  const ts = useTranslations("school.library.status");
  const locale = useLocale();
  const { school } = useSchool();
  const [filters, setFilters] = useState<BrowseFilters>(EMPTY_FILTERS);
  // The title text is sent after the person stopped typing; the other filters apply at once.
  const q = useDebounced(filters.q, 350);
  const effective = { ...filters, q };
  const { query, items } = useResources(school.id, effective);
  const grades = useGrades(school.id);
  const subjects = useSubjects(school.id);
  const categories = useCategories(school.id);
  const names = useNameLookup(school.id);
  const set = (patch: Partial<BrowseFilters>) => setFilters((prev) => ({ ...prev, ...patch }));
  const active = activeFilterCount(filters);
  const typeCodes = resourceTypes.length > 0 ? resourceTypes : [...KNOWN_TYPES];
  const shortSearch = filters.q.trim().length > 0 && !searchTextOf(filters.q);

  return (
    <div className="flex flex-col gap-4" data-testid="library-browse">
      <form role="search" aria-label={t("filters.label")} className="flex flex-col gap-3 rounded-2xl border bg-card p-4" onSubmit={(event) => event.preventDefault()}>
        <FormField label={t("filters.search")} hint={shortSearch ? t("filters.searchShort", { min: SEARCH_MIN }) : t("filters.searchHint", { min: SEARCH_MIN })}>
          {(props) => (
            <div className="relative">
              <SearchIcon className="pointer-events-none absolute start-3 top-1/2 size-4 -translate-y-1/2 text-muted-foreground" aria-hidden />
              <Input {...props} type="search" className="ps-9" maxLength={SEARCH_MAX} value={filters.q} onChange={(e) => set({ q: e.target.value })} data-testid="library-search" />
            </div>
          )}
        </FormField>
        <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-3">
          <SelectField label={t("filters.grade")} value={filters.gradeLevelId} onChange={(value) => set({ gradeLevelId: value })} options={(grades.data ?? []).filter((g) => g.active).map((g) => ({ value: g.id, label: g.name }))} noneLabel={t("filters.allGrades")} />
          <SelectField label={t("filters.subject")} value={filters.subjectId} onChange={(value) => set({ subjectId: value })} options={(subjects.data ?? []).filter((s) => s.active).map((s) => ({ value: s.id, label: s.name }))} noneLabel={t("filters.allSubjects")} />
          <SelectField
            label={t("filters.category")}
            value={filters.categoryId}
            onChange={(value) => set({ categoryId: value })}
            options={categoryOptions(categories.data, locale).map((c) => ({ value: c.id, label: `${"– ".repeat(c.depth)}${c.label}` }))}
            noneLabel={t("filters.allCategories")}
          />
          <SelectField
            label={t("filters.type")}
            value={filters.resourceType}
            onChange={(value) => set({ resourceType: value })}
            options={typeCodes.map((code) => ({ value: code, label: (KNOWN_TYPES as readonly string[]).includes(code) ? tt(code as (typeof KNOWN_TYPES)[number]) : code }))}
            noneLabel={t("filters.allTypes")}
          />
          <SelectField
            label={t("filters.language")}
            value={filters.languageCode}
            onChange={(value) => set({ languageCode: value })}
            options={school.country.languageCodes.map((code) => ({ value: code, label: languageLabel(code, locale) }))}
            noneLabel={t("filters.allLanguages")}
          />
          <ObjectiveFilter schoolId={school.id} objectiveId={filters.objectiveId} onChange={(objective) => set({ objectiveId: objective?.id ?? "" })} />
          {canContribute || canManage ? (
            <SelectField
              label={t("filters.status")}
              value={filters.status || "PUBLISHED"}
              onChange={(value) => set({ status: value })}
              options={LIST_STATUSES.map((status) => ({ value: status, label: ts(status) }))}
            />
          ) : null}
        </div>
        <div className="flex flex-wrap items-center justify-between gap-2">
          {canContribute ? <CheckboxField label={t("filters.mine")} checked={filters.mine} onChange={(mine) => set({ mine })} /> : <span />}
          {active > 0 || filters.q ? (
            <Button type="button" variant="ghost" onClick={() => setFilters(EMPTY_FILTERS)} data-testid="library-clear">
              {t("filters.clear")}
            </Button>
          ) : null}
        </div>
      </form>

      {query.isPending ? (
        <LoadingRows rows={4} />
      ) : query.isError ? (
        <ErrorNotice message={errorMessage(query.error, t("listFailed"))} onRetry={() => void query.refetch()} />
      ) : items.length === 0 ? (
        <EmptyNotice icon={LibraryBigIcon}>{isUnfiltered(effective) ? (canContribute ? t("emptyContributor") : t("empty")) : t("noMatch")}</EmptyNotice>
      ) : (
        <ul className="grid gap-3 md:grid-cols-2" aria-label={t("listLabel")} data-testid="library-list">
          {items.map((resource) => (
            <ResourceCard key={resource.id} resource={resource} href={resourcePath(school.slug, resource.id)} names={names} />
          ))}
        </ul>
      )}
      <LoadMore hasMore={!!query.hasNextPage} loading={query.isFetchingNextPage} onClick={() => void query.fetchNextPage()} />
    </div>
  );
}
