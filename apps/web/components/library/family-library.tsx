"use client";

import { useQuery } from "@tanstack/react-query";
import { ArrowLeftIcon, FlagIcon, LibraryBigIcon, SearchIcon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useMemo, useState } from "react";
import { FormField } from "@/components/console/form-field";
import { EmptyNotice, ErrorNotice, LoadMore, LoadingRows } from "@/components/console/states";
import { NothingHere } from "@/components/moderation/nothing-here";
import { ReportDialog } from "@/components/moderation/report-dialog";
import { SelectField } from "@/components/school/fields";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Link } from "@/i18n/navigation";
import { errorMessage } from "@/lib/console/errors";
import { familyKeys, fetchMyChildren } from "@/lib/family/queries";
import { EMPTY_FILTERS, isUnfiltered, SEARCH_MAX, searchTextOf, SEARCH_MIN, type BrowseFilters } from "@/lib/library/filters";
import { familyLibraryBase, familyResourcePath, schoolsOfChildren, type LibraryAudience, type LibrarySchool } from "@/lib/library/family";
import { LIBRARY_GC_MS, lk } from "@/lib/library/queries";
import { categoryLabel, categoryOptions, isFeatureOff, isNothingHere, KNOWN_TYPES } from "@/lib/library/view";
import { fetchGrades, fetchSubjects } from "@/lib/school/queries";
import { useDebounced } from "@/lib/school/use-debounced";
import { LicenseBadge, useTypeLabel } from "./badges";
import { ObjectiveList } from "./objectives";
import { ResourceCard, type NameLookup } from "./resource-card";
import { ResourceViewer } from "./resource-viewer";
import { FeatureOffNotice } from "./states";
import { useCategories, useLibraryCapabilities, useLibrarySchools, useResource, useResources } from "./use-library";

/**
 * A student's library: the published resources of the schools they study in where the library is on, exactly as the API lists
 * them for a student (the access rules of each resource decide, never this screen).
 */
export function StudentLibrary({ schools }: { schools: readonly LibrarySchool[] }) {
  return <LibraryScreen audience="student" schools={schools} />;
}

/** A guardian's library: the same, for the schools their children study in (links that allow academics). */
export function GuardianLibrary() {
  const t = useTranslations("school.library.family");
  const children = useQuery({ queryKey: familyKeys.children, queryFn: fetchMyChildren, gcTime: LIBRARY_GC_MS });
  const schools = useMemo(() => schoolsOfChildren(children.data?.children ?? []), [children.data]);
  if (children.isPending) return <LoadingRows rows={3} />;
  if (children.isError) return <ErrorNotice message={errorMessage(children.error, t("loadFailed"))} onRetry={() => void children.refetch()} />;
  return <LibraryScreen audience="guardian" schools={schools} />;
}

function LibraryScreen({ audience, schools }: { audience: LibraryAudience; schools: readonly LibrarySchool[] }) {
  const t = useTranslations("school.library.family");
  const enabledIds = useLibrarySchools(schools.map((s) => s.schoolId));
  const [picked, setPicked] = useState("");
  const options = schools.filter((s) => enabledIds.includes(s.schoolId));
  const school = options.find((s) => s.schoolId === picked) ?? options[0];

  return (
    <section className="flex flex-col gap-5" aria-labelledby="family-library-title" data-testid="family-library">
      <header className="flex flex-col gap-1">
        <h1 id="family-library-title" className="flex items-center gap-3 text-3xl font-bold">
          <LibraryBigIcon className="size-7 text-brand" aria-hidden />
          {t("title")}
        </h1>
        <p className="text-muted-foreground">{t(audience === "student" ? "subtitleStudent" : "subtitleGuardian")}</p>
      </header>
      {!school ? (
        <FeatureOffNotice />
      ) : (
        <>
          {options.length > 1 ? (
            <SelectField label={t("school")} value={school.schoolId} onChange={setPicked} options={options.map((s) => ({ value: s.schoolId, label: s.schoolName }))} className="max-w-sm" />
          ) : (
            <p className="text-sm font-medium text-muted-foreground">{school.schoolName}</p>
          )}
          <Browse key={school.schoolId} audience={audience} schoolId={school.schoolId} />
        </>
      )}
    </section>
  );
}

/**
 * Names of the school's categories and, for a student, of its grades and subjects (a guardian may not read those lists, so a
 * card shows the kind and the category only). An unknown id shows nothing.
 */
function useFamilyNames(schoolId: string, audience: LibraryAudience): NameLookup {
  const locale = useLocale();
  const categories = useCategories(schoolId).data;
  const own = audience === "student";
  const grades = useQuery({ queryKey: lk.grades(schoolId), queryFn: () => fetchGrades(schoolId), enabled: own, gcTime: LIBRARY_GC_MS, staleTime: 5 * 60_000, retry: false }).data;
  const subjects = useQuery({ queryKey: lk.subjects(schoolId), queryFn: () => fetchSubjects(schoolId), enabled: own, gcTime: LIBRARY_GC_MS, staleTime: 5 * 60_000, retry: false }).data;
  return useMemo(
    () => ({
      grade: (id) => grades?.find((g) => g.id === id)?.name ?? "",
      subject: (id) => subjects?.find((s) => s.id === id)?.name ?? "",
      category: (id) => categoryLabel(categories, id, locale),
    }),
    [grades, subjects, categories, locale],
  );
}

function Browse({ audience, schoolId }: { audience: LibraryAudience; schoolId: string }) {
  const t = useTranslations("school.library");
  const tf = useTranslations("school.library.family");
  const locale = useLocale();
  const caps = useLibraryCapabilities(schoolId);
  const [filters, setFilters] = useState<BrowseFilters>(EMPTY_FILTERS);
  const q = useDebounced(filters.q, 350);
  const effective = { ...filters, q };
  const { query, items } = useResources(schoolId, effective);
  const categories = useCategories(schoolId);
  const names = useFamilyNames(schoolId, audience);
  const typeLabel = useTypeLabel();
  const subjects = useQuery({ queryKey: lk.subjects(schoolId), queryFn: () => fetchSubjects(schoolId), enabled: audience === "student", gcTime: LIBRARY_GC_MS, staleTime: 5 * 60_000, retry: false });
  const set = (patch: Partial<BrowseFilters>) => setFilters((prev) => ({ ...prev, ...patch }));
  const shortSearch = filters.q.trim().length > 0 && !searchTextOf(filters.q);
  const typeCodes = caps.data && caps.data.resourceTypes.length > 0 ? caps.data.resourceTypes : [...KNOWN_TYPES];
  const hasFilters = filters.q !== "" || filters.resourceType !== "" || filters.categoryId !== "" || filters.subjectId !== "";

  return (
    <div className="flex flex-col gap-4" data-testid="family-library-browse">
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
          <SelectField label={t("filters.type")} value={filters.resourceType} onChange={(value) => set({ resourceType: value })} options={typeCodes.map((code) => ({ value: code, label: typeLabel(code) }))} noneLabel={t("filters.allTypes")} />
          <SelectField
            label={t("filters.category")}
            value={filters.categoryId}
            onChange={(value) => set({ categoryId: value })}
            options={categoryOptions(categories.data, locale).map((c) => ({ value: c.id, label: `${"– ".repeat(c.depth)}${c.label}` }))}
            noneLabel={t("filters.allCategories")}
          />
          {audience === "student" ? (
            <SelectField label={t("filters.subject")} value={filters.subjectId} onChange={(value) => set({ subjectId: value })} options={(subjects.data ?? []).filter((s) => s.active).map((s) => ({ value: s.id, label: s.name }))} noneLabel={t("filters.allSubjects")} />
          ) : null}
        </div>
        {hasFilters ? (
          <div>
            <Button type="button" variant="ghost" onClick={() => setFilters(EMPTY_FILTERS)} data-testid="library-clear">
              {t("filters.clear")}
            </Button>
          </div>
        ) : null}
      </form>

      {query.isPending ? (
        <LoadingRows rows={4} />
      ) : query.isError ? (
        isFeatureOff(query.error) ? (
          <FeatureOffNotice />
        ) : (
          <ErrorNotice message={errorMessage(query.error, t("listFailed"))} onRetry={() => void query.refetch()} />
        )
      ) : items.length === 0 ? (
        <EmptyNotice icon={LibraryBigIcon}>{isUnfiltered(effective) ? tf("empty") : t("noMatch")}</EmptyNotice>
      ) : (
        <ul className="grid gap-3 md:grid-cols-2" aria-label={t("listLabel")} data-testid="library-list">
          {items.map((resource) => (
            <ResourceCard key={resource.id} resource={resource} href={familyResourcePath(audience, schoolId, resource.id)} names={names} />
          ))}
        </ul>
      )}
      <LoadMore hasMore={!!query.hasNextPage} loading={query.isFetchingNextPage} onClick={() => void query.fetchNextPage()} />
    </div>
  );
}

/**
 * One resource for a student or a guardian: how to read it (the viewer, which signs links only where the API allows), the
 * licence, the facts and the report button when the resource's own `capabilities` say so. No edit or sharing controls exist
 * here. Nothing is put in the address bar, the tab title, storage or a log.
 */
export function FamilyResource({ audience, schoolId, resourceId }: { audience: LibraryAudience; schoolId: string; resourceId: string }) {
  const t = useTranslations("school.library.resource");
  const tf = useTranslations("school.library.family");
  const tm = useTranslations("school.library.meta");
  const query = useResource(schoolId, resourceId);
  const names = useFamilyNames(schoolId, audience);
  const typeLabel = useTypeLabel();
  const [reporting, setReporting] = useState(false);
  const backHref = familyLibraryBase(audience);

  if (query.isPending) return <LoadingRows rows={4} />;
  if (query.isError) {
    if (isFeatureOff(query.error)) return <FeatureOffNotice />;
    if (isNothingHere(query.error)) return <NothingHere homeHref={backHref} />;
    return <ErrorNotice message={errorMessage(query.error, t("failed"))} onRetry={() => void query.refetch()} />;
  }
  const resource = query.data;
  const facts: [string, string][] = [
    [tm("type"), typeLabel(resource.resourceType)],
    [tm("grade"), names.grade(resource.gradeLevelId)],
    [tm("subject"), names.subject(resource.subjectId)],
    [tm("category"), names.category(resource.categoryId)],
    [tm("author"), resource.authorName ?? ""],
    [tm("publisher"), resource.publisher ?? ""],
  ];

  return (
    <article className="flex flex-col gap-4" data-testid="family-library-resource">
      <Link href={familyLibraryBase(audience)} className="inline-flex min-h-11 w-fit items-center gap-1.5 text-sm font-medium text-brand underline-offset-2 hover:underline">
        <ArrowLeftIcon className="size-4" aria-hidden />
        {tf("back")}
      </Link>
      <h1 className="flex items-center gap-3 text-3xl font-bold [overflow-wrap:anywhere]">
        <LibraryBigIcon className="size-7 shrink-0 text-brand" aria-hidden />
        {resource.title}
      </h1>
      <div className="flex flex-wrap items-center gap-2">
        <LicenseBadge code={resource.licenseType} />
        {resource.capabilities.canReport ? (
          <Button type="button" variant="ghost" className="w-fit" onClick={() => setReporting(true)} data-testid="library-report">
            <FlagIcon aria-hidden />
            {t("report")}
          </Button>
        ) : null}
      </div>
      <ResourceViewer resource={resource} canManage={false} />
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
      </section>
      <ObjectiveList schoolId={schoolId} resourceId={resource.id} canEdit={false} />
      {reporting ? <ReportDialog target={{ type: "LIBRARY_RESOURCE", id: resource.id }} onClose={() => setReporting(false)} /> : null}
    </article>
  );
}
