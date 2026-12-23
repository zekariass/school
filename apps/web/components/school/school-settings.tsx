"use client";

import { BellIcon, FolderOpenIcon, GraduationCapIcon, ShieldCheckIcon, HeartHandshakeIcon, MessageCircleIcon, ReceiptTextIcon, SchoolIcon, UsersIcon, CalendarClockIcon, ChartNoAxesColumnIcon, ClipboardCheckIcon, HashIcon, ImagesIcon, MegaphoneIcon, SearchIcon, SettingsIcon, SlidersHorizontalIcon, TrophyIcon, CalendarDaysIcon, NotebookPenIcon, ClipboardListIcon, FileBadgeIcon } from "lucide-react";
import { useQuery } from "@tanstack/react-query";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { ErrorNotice, LoadingRows } from "@/components/console/states";
import { SourceBadge } from "@/components/console/source-badge";
import { ValueEditor } from "@/components/console/settings-view";
import { useSubmit } from "@/components/console/use-submit";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Card, CardContent } from "@/components/ui/card";
import { ensureOk, unwrap } from "@/lib/api-error";
import { getBrowserApi } from "@/lib/api-client";
import { editorKindFor, parseEditorText, summarizeValue, toEditorText } from "@/lib/console/definitions";
import { errorMessage, fieldErrors } from "@/lib/console/errors";
import { SP } from "@/lib/school/access";
import { ATTENDANCE_MODULE, attendanceSettingId } from "@/lib/attendance/settings";
import { ENGAGEMENT_MODULE, engagementSettingId } from "@/lib/points/settings";
import { FEED_MODULE, feedSettingId } from "@/lib/feed/settings";
import { ANNOUNCEMENTS_MODULE, announcementSettingId } from "@/lib/announcements/settings";
import { CALENDAR_MODULE, calendarSettingId } from "@/lib/calendar/settings";
import { GRADING_MODULE, gradingSettingId } from "@/lib/grading/settings";
import { REPORTCARDS_MODULE, reportCardsSettingId } from "@/lib/reportcards/settings";
import { PORTFOLIO_MODULE, portfolioSettingId } from "@/lib/portfolio/settings";
import { LESSON_PLANS_MODULE, lessonPlanSettingId } from "@/lib/lesson-plans/settings";
import { ASSIGNMENTS_MODULE, assignmentSettingId } from "@/lib/assignments/settings";
import { Link } from "@/i18n/navigation";
import { filterGroups, groupSettings, moduleAnchor, ownCount, type SchoolSetting, type SettingGroup } from "@/lib/school/settings";
import { cn } from "@/lib/utils";
import { definitionsKey, fetchConfiguration, fetchDefinitions, sk } from "@/lib/school/queries";
import { ADDRESS_SETTING_KEYS } from "@/lib/school/address";
import { LimitsNotice } from "@/components/attendance/qr/limits-notice";
import { METHODS_SETTING_KEY, MethodsEditor } from "@/components/attendance/qr/methods-editor";
import { PageHeader } from "./page-header";
import { RequirePermission } from "./require-permission";
import { SchoolAddressSection } from "./school-address";
import { useSchool } from "./school-context";
import { pageContainerClass } from "@/components/school/page-header";
import { Notice } from "@/components/ui/notice";

/** The icon of each module's section (a module without one gets the generic sliders). Decoration only. */
function ModuleIcon({ module, className }: { module: string; className?: string }) {
  switch (module) {
    case ANNOUNCEMENTS_MODULE:
      return <MegaphoneIcon aria-hidden className={className} />;
    case ATTENDANCE_MODULE:
      return <ClipboardCheckIcon aria-hidden className={className} />;
    case FEED_MODULE:
      return <ImagesIcon aria-hidden className={className} />;
    case ENGAGEMENT_MODULE:
      return <TrophyIcon aria-hidden className={className} />;
    case CALENDAR_MODULE:
      return <CalendarDaysIcon aria-hidden className={className} />;
    case GRADING_MODULE:
      return <GraduationCapIcon aria-hidden className={className} />;
    case REPORTCARDS_MODULE:
      return <FileBadgeIcon aria-hidden className={className} />;
    case PORTFOLIO_MODULE:
      return <FolderOpenIcon aria-hidden className={className} />;
    case LESSON_PLANS_MODULE:
      return <NotebookPenIcon aria-hidden className={className} />;
    case ASSIGNMENTS_MODULE:
      return <ClipboardListIcon aria-hidden className={className} />;
    case "messaging":
      return <MessageCircleIcon aria-hidden className={className} />;
    case "guardians":
      return <HeartHandshakeIcon aria-hidden className={className} />;
    case "fees":
      return <ReceiptTextIcon aria-hidden className={className} />;
    case "classes":
      return <SchoolIcon aria-hidden className={className} />;
    case "students":
      return <UsersIcon aria-hidden className={className} />;
    case "notifications":
      return <BellIcon aria-hidden className={className} />;
    case "timetable":
      return <CalendarClockIcon aria-hidden className={className} />;
    default:
      return <SlidersHorizontalIcon aria-hidden className={className} />;
  }
}

/** The title and description of a setting, in the person's language where the module has texts for it. */
function useSettingTexts() {
  const tp = useTranslations("school.points.settings");
  const ta = useTranslations("school.attendance.settings");
  const tf = useTranslations("school.feed.settings");
  const tn = useTranslations("school.announcements.settings");
  const tcal = useTranslations("school.calendar.settings");
  const tg = useTranslations("school.grading.settings");
  const tpf = useTranslations("school.portfolio.settings");
  const tlp = useTranslations("school.lessonPlans.settings");
  const trc = useTranslations("school.reportcards.settings");
  const tas = useTranslations("school.assignments.settings");
  return (setting: Pick<SchoolSetting, "key" | "description">) => {
    const reportCardId = reportCardsSettingId(setting.key);
    if (reportCardId) return { title: trc(`${reportCardId}.title`), description: trc(`${reportCardId}.description`) };
    const assignmentId = assignmentSettingId(setting.key);
    if (assignmentId) return { title: tas(`${assignmentId}.title`), description: tas(`${assignmentId}.description`) };
    const lessonPlanId = lessonPlanSettingId(setting.key);
    if (lessonPlanId) return { title: tlp(`${lessonPlanId}.title`), description: tlp(`${lessonPlanId}.description`) };
    const engagementId = engagementSettingId(setting.key);
    const attendanceId = attendanceSettingId(setting.key);
    const feedId = feedSettingId(setting.key);
    const announcementId = announcementSettingId(setting.key);
    const calendarId = calendarSettingId(setting.key);
    const gradingId = gradingSettingId(setting.key);
    if (gradingId) return { title: tg(`${gradingId}.title`), description: tg(`${gradingId}.description`) };
    const portfolioId = portfolioSettingId(setting.key);
    if (portfolioId) return { title: tpf(`${portfolioId}.title`), description: tpf(`${portfolioId}.description`) };
    const title = engagementId ? tp(`${engagementId}.title`) : attendanceId ? ta(`${attendanceId}.title`) : feedId ? tf(`${feedId}.title`) : announcementId ? tn(`${announcementId}.title`) : calendarId ? tcal(`${calendarId}.title`) : null;
    const description = engagementId ? tp(`${engagementId}.description`) : attendanceId ? ta(`${attendanceId}.description`) : feedId ? tf(`${feedId}.description`) : announcementId ? tn(`${announcementId}.description`) : calendarId ? tcal(`${calendarId}.description`) : (setting.description ?? null);
    return { title, description };
  };
}

/**
 * The words for an option of a setting that offers a list of choices (`NONE`, `STAFF`, `OWN`): the catalog's text for that
 * setting and option, or nothing (the editor then shows the code). The setting's key goes in with its dots as underscores.
 */
function useOptionLabel() {
  const t = useTranslations("school.settings.options");
  return (settingKey: string) => (option: string) => {
    const path = `${settingKey.replace(/\./g, "_")}.${option}`;
    return t.has(path as never) ? t(path as never) : undefined;
  };
}

/** The name of a module's section: the module's own words where it has them, then the general list of module names, otherwise the module's identifier. */
function useModuleLabel() {
  const tm = useTranslations("school.settings.modules");
  const tp = useTranslations("school.points.settings");
  const ta = useTranslations("school.attendance.settings");
  const tf = useTranslations("school.feed.settings");
  const tn = useTranslations("school.announcements.settings");
  const tcal = useTranslations("school.calendar.settings");
  const tg = useTranslations("school.grading.settings");
  const tpf = useTranslations("school.portfolio.settings");
  const tlp = useTranslations("school.lessonPlans.settings");
  const trc = useTranslations("school.reportcards.settings");
  const tas = useTranslations("school.assignments.settings");
  return (module: string) =>
    module === REPORTCARDS_MODULE ? trc("module") : module === ASSIGNMENTS_MODULE ? tas("module") : module === LESSON_PLANS_MODULE ? tlp("module") : module === PORTFOLIO_MODULE ? tpf("module") : module === GRADING_MODULE ? tg("module") : module === ENGAGEMENT_MODULE ? tp("module") : module === ATTENDANCE_MODULE ? ta("module") : module === FEED_MODULE ? tf("module") : module === ANNOUNCEMENTS_MODULE ? tn("module") : module === CALENDAR_MODULE ? tcal("module") : tm.has(module as never) ? tm(module as never) : module;
}

/**
 * The school's own settings: every setting a school may change, its effective value and where that comes from. A search
 * and a "set for my school" filter narrow the list; on a wide screen the sections are listed beside it, on a phone as a
 * scrolling row of chips.
 */
export function SchoolSettingsView() {
  const t = useTranslations("school.settings");
  const { school, permissions } = useSchool();
  const textsOf = useSettingTexts();
  const [query, setQuery] = useState("");
  const [ownOnly, setOwnOnly] = useState(false);
  const definitions = useQuery({ queryKey: definitionsKey, queryFn: fetchDefinitions, staleTime: 600_000 });
  const configuration = useQuery({
    queryKey: sk.configuration(school.id),
    queryFn: () => fetchConfiguration(school.id),
  });

  let body: React.ReactNode;
  if (definitions.isPending || configuration.isPending) {
    body = <LoadingRows rows={5} />;
  } else if (definitions.isError || configuration.isError) {
    body = (
      <ErrorNotice
        message={errorMessage(definitions.error ?? configuration.error, t("loadFailed"))}
        onRetry={() => {
          void definitions.refetch();
          void configuration.refetch();
        }}
      />
    );
  } else {
    // the printed contact lines are edited with the address, above
    const listed = definitions.data.settings.filter((d) => !ADDRESS_SETTING_KEYS.includes(d.key));
    const all = groupSettings(listed, configuration.data.settings);
    const groups = filterGroups(all, { query, ownOnly }, textsOf);
    body = (
      <div className="flex flex-col gap-4">
        <div className="flex flex-wrap items-center gap-3">
          <div className="relative min-w-56 flex-1">
            <SearchIcon aria-hidden className="pointer-events-none absolute start-3.5 top-1/2 size-4 -translate-y-1/2 text-muted-foreground" />
            <Input
              type="search"
              value={query}
              onChange={(e) => setQuery(e.target.value)}
              placeholder={t("searchPlaceholder")}
              aria-label={t("searchLabel")}
              className="ps-10"
              data-testid="settings-search"
            />
          </div>
          <label className="flex min-h-11 cursor-pointer items-center gap-2 text-label">
            <input type="checkbox" checked={ownOnly} onChange={(e) => setOwnOnly(e.target.checked)} className="size-5 accent-primary" data-testid="settings-own-only" />
            {t("ownOnly")}
          </label>
        </div>
        {groups.length === 0 ? (
          <Notice tone="neutral" role="status" data-testid="settings-no-matches">
            {t("noMatches")}
          </Notice>
        ) : (
          <div className="grid grid-cols-[minmax(0,1fr)] gap-6 lg:grid-cols-[14rem_minmax(0,1fr)]">
            <SectionNav groups={groups} />
            <div className="flex flex-col gap-6">
              {groups.map((group) => (
                <ModuleCard key={group.module} group={group} />
              ))}
            </div>
          </div>
        )}
      </div>
    );
  }

  return (
    <RequirePermission anyOf={[SP.settings]}>
      <div className={pageContainerClass("wide")}>
        <PageHeader
          icon={SettingsIcon}
          title={t("title")}
          description={t("subtitle")}
          actions={
            <>
              {permissions.has(SP.idcardsManage) ? (
                <Button asChild variant="outline">
                  <Link href={`/s/${encodeURIComponent(school.slug)}/settings/student-numbers`}>
                    <HashIcon className="size-4" aria-hidden />
                    {t("studentNumbersLink")}
                  </Link>
                </Button>
              ) : null}
              {permissions.has(SP.staff) ? (
                <Button asChild variant="outline">
                  <Link href={`/s/${encodeURIComponent(school.slug)}/settings/safeguarding-leads`}>
                    <ShieldCheckIcon className="size-4" aria-hidden />
                    {t("leadsLink")}
                  </Link>
                </Button>
              ) : null}
              <Button asChild variant="outline">
                <Link href={`/s/${encodeURIComponent(school.slug)}/settings/numbers`}>
                  <ChartNoAxesColumnIcon className="size-4" aria-hidden />
                  {t("numbersLink")}
                </Link>
              </Button>
            </>
          }
        />
        <SchoolAddressSection />
        {body}
      </div>
    </RequirePermission>
  );
}

/** Jump links to the sections: a sticky list beside the cards on a wide screen, a scrolling row of chips on a phone. */
function SectionNav({ groups }: { groups: readonly SettingGroup[] }) {
  const t = useTranslations("school.settings");
  const label = useModuleLabel();
  return (
    <nav aria-label={t("sectionsLabel")} className="lg:sticky lg:top-24 lg:self-start">
      <ul className="-mx-4 flex gap-2 overflow-x-auto px-4 pb-1 lg:mx-0 lg:flex-col lg:gap-1 lg:overflow-visible lg:px-0">
        {groups.map((group) => {
          const own = ownCount(group);
          return (
            <li key={group.module} className="shrink-0">
              <a
                href={`#${moduleAnchor(group.module)}`}
                className="flex min-h-11 items-center gap-2.5 rounded-md border bg-card px-4 text-sm font-semibold transition-colors outline-none hover:bg-raised focus-visible:ring-2 focus-visible:ring-ring lg:border-transparent lg:bg-transparent"
              >
                <ModuleIcon module={group.module} className="size-4 text-brand" />
                <span className={cn("min-w-0 flex-1", label(group.module) === group.module && "capitalize")}>{label(group.module)}</span>
                {own > 0 ? (
                  <span className="grid min-w-5 place-items-center rounded-full bg-primary px-1.5 text-xs leading-5 font-bold text-primary-foreground" aria-label={t("ownCount", { count: own })}>
                    {own}
                  </span>
                ) : null}
              </a>
            </li>
          );
        })}
      </ul>
    </nav>
  );
}

function ModuleCard({ group }: { group: SettingGroup }) {
  const t = useTranslations("school.settings");
  const label = useModuleLabel();
  const own = ownCount(group);
  return (
    <section id={moduleAnchor(group.module)} aria-labelledby={`${moduleAnchor(group.module)}-title`} className="scroll-mt-24">
      <Card className="gap-0 py-0">
        <header className="flex items-center gap-3 border-b px-5 py-4">
          <span aria-hidden className="grid size-10 shrink-0 place-items-center rounded-md bg-primary-soft">
            <ModuleIcon module={group.module} className="size-5 text-brand" />
          </span>
          <div className="min-w-0">
            <h2 id={`${moduleAnchor(group.module)}-title`} className={cn("font-heading text-heading", label(group.module) === group.module && "capitalize")}>
              {label(group.module)}
            </h2>
            <p className="text-callout text-muted-foreground">{t("groupCount", { count: group.settings.length, own })}</p>
          </div>
        </header>
        <CardContent className="flex flex-col divide-y px-0">
          {group.settings.map((setting) => (
            // Remount when the stored value changes so a saved draft shows the new effective value.
            <SettingRow key={`${setting.key}:${JSON.stringify(setting.value)}:${setting.source}`} setting={setting} />
          ))}
        </CardContent>
      </Card>
    </section>
  );
}

function SettingRow({ setting }: { setting: SettingGroup["settings"][number] }) {
  const t = useTranslations("school.settings");
  const textsOf = useSettingTexts();
  const optionLabelOf = useOptionLabel();
  const { title: localizedTitle, description: localizedDescription } = textsOf(setting);
  const { school } = useSchool();
  const kind = editorKindFor(setting.valueSchema);
  const stored = toEditorText(kind, setting.value);
  const [draft, setDraft] = useState<string | null>(null);
  const [parseError, setParseError] = useState(false);
  const text = draft ?? stored;
  const dirty = draft !== null && draft !== stored;
  const own = setting.source === "SCHOOL";

  const save = useSubmit({
    mutationFn: async (nextText: string) => {
      const parsed = parseEditorText(kind, nextText);
      if (!parsed.ok) throw new Error("unparseable");
      return unwrap(
        await getBrowserApi().PUT("/api/v1/platform/settings", {
          body: { key: setting.key, scope: { type: "SCHOOL", schoolId: school.id }, value: parsed.value },
        }),
      );
    },
    invalidate: [sk.configuration(school.id)],
    successMessage: t("saved", { key: setting.key }),
    errorFallback: t("saveFailed"),
    toastOnError: false,
    onSuccess: () => setDraft(null),
  });
  const reset = useSubmit({
    mutationFn: async () =>
      ensureOk(
        await getBrowserApi().DELETE("/api/v1/platform/settings", {
          params: { query: { key: setting.key, scopeType: "SCHOOL", schoolId: school.id } },
        }),
      ),
    invalidate: [sk.configuration(school.id)],
    successMessage: t("resetDone", { key: setting.key }),
    errorFallback: t("saveFailed"),
    toastOnError: false,
    onSuccess: () => setDraft(null),
  });

  const inputId = `school-setting-${setting.key}`;
  const serverError = save.isError
    ? (fieldErrors(save.error).value ?? errorMessage(save.error, t("saveFailed")))
    : reset.isError
      ? errorMessage(reset.error, t("saveFailed"))
      : null;

  const showActions = dirty || save.isPending;
  return (
    <div
      className={cn("flex flex-col gap-3 border-s-4 px-5 py-4", own ? "border-s-primary" : "border-s-transparent")}
      data-testid={`setting-${setting.key}`}
    >
      <div className="flex flex-wrap items-start justify-between gap-x-6 gap-y-3">
        <div className="min-w-0 flex-1 basis-64">
          {localizedTitle ? <p className="font-heading text-label font-bold">{localizedTitle}</p> : null}
          <label htmlFor={inputId} className={localizedTitle ? "block font-mono text-xs break-all text-muted-foreground" : "block font-mono text-sm font-semibold break-all"}>
            {setting.key}
          </label>
          {localizedDescription ? <p className="pt-1 text-sm text-muted-foreground">{localizedDescription}</p> : null}
          <p className="flex flex-wrap items-center gap-2 pt-2 text-xs text-muted-foreground">
            <span className="inline-flex items-center gap-1.5">
              {t("effectiveFrom")}
              <SourceBadge source={setting.source} />
            </span>
            <Badge variant="outline">{t("default", { value: kind.kind === "enum" ? (optionLabelOf(setting.key)(String(setting.defaultValue)) ?? summarizeValue(setting.defaultValue, 60)) : summarizeValue(setting.defaultValue, 60) })}</Badge>
          </p>
        </div>
        <div className={cn("flex min-w-0 flex-col gap-2", kind.kind === "boolean" ? "items-end" : "w-full sm:w-72")}>
          {setting.key === METHODS_SETTING_KEY ? (
            <MethodsEditor
              text={text}
              onText={(next) => {
                setDraft(next);
                setParseError(false);
              }}
            />
          ) : (
            <ValueEditor
              id={inputId}
              kind={kind}
              optionLabel={optionLabelOf(setting.key)}
              text={text}
              onText={(next) => {
                setDraft(next);
                setParseError(false);
              }}
            />
          )}
          {showActions || own ? (
            <div className="flex flex-wrap gap-2">
              {showActions ? (
                <Button
                  size="sm"
                  disabled={save.isPending || !dirty}
                  onClick={() => {
                    const parsed = parseEditorText(kind, text);
                    setParseError(!parsed.ok);
                    if (parsed.ok) save.mutate(text);
                  }}
                >
                  {save.isPending ? t("saving") : t("save")}
                </Button>
              ) : null}
              {own ? (
                <Button size="sm" variant="outline" onClick={() => reset.mutate()} disabled={reset.isPending}>
                  {t("reset")}
                </Button>
              ) : null}
            </div>
          ) : null}
        </div>
      </div>
      {setting.key === METHODS_SETTING_KEY ? <LimitsNotice context="settings" /> : null}
      {parseError ? (
        <p role="alert" className="text-sm font-medium text-destructive">
          {t("invalidValue")}
        </p>
      ) : null}
      {serverError ? (
        <p role="alert" className="text-sm font-medium text-destructive">
          {serverError}
        </p>
      ) : null}
    </div>
  );
}
