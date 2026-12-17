"use client";

import { CalendarPlusIcon, ChevronRightIcon, ClipboardCheckIcon, NotebookPenIcon, PlusIcon, SettingsIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { useFormatDate, useFormatInstant } from "@/components/calendar-preference";
import { EmptyNotice, ErrorNotice, LoadMore, LoadingRows } from "@/components/console/states";
import { SelectField } from "@/components/school/fields";
import { pageContainerClass, PageHeader } from "@/components/school/page-header";
import { useSchool } from "@/components/school/school-context";
import { Button } from "@/components/ui/button";
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs";
import { Link } from "@/i18n/navigation";
import { errorMessage } from "@/lib/console/errors";
import { plansTabs, TAB_SCOPE, type PlansTab } from "@/lib/lesson-plans/access";
import { lessonPlanPath, lessonPlanSetupPath } from "@/lib/lesson-plans/paths";
import { classFilterOptions, planWhen, seenClasses } from "@/lib/lesson-plans/plan";
import { LEVELS, STATUSES, type Capabilities, type Level, type PlanSummary, type Status } from "@/lib/lesson-plans/types";
import { LevelBadge, StatusBadge } from "./badges";
import { LessonPlansGate } from "./gate";
import { NewPlanDialog } from "./new-plan-dialog";
import { useCapabilities, useClassChoices, usePlans } from "./use-lesson-plans";
import { WeekDialog } from "./week-dialog";

/**
 * The lesson plans of a school workspace: the person's own, the queue of submitted plans they may decide, and everything else
 * they may read, each exactly as the API lists it. Staff only; the feature ships off.
 */
export function LessonPlansView() {
  const t = useTranslations("school.lessonPlans.page");
  return (
    <div className={pageContainerClass("wide")}>
      <PageHeader icon={NotebookPenIcon} title={t("title")} description={t("subtitle")} actions={<Actions />} />
      <LessonPlansGate>{(caps) => <Screens caps={caps} />}</LessonPlansGate>
    </div>
  );
}

function Actions() {
  const t = useTranslations("school.lessonPlans.page");
  const caps = useCapabilities().data;
  const [dialog, setDialog] = useState<"new" | "week" | null>(null);
  const { school } = useSchool();
  if (!caps?.enabled || !(caps.canCreate || caps.canManage)) return null;
  return (
    <>
      {caps.canManage ? (
        <Button asChild variant="outline" className="min-h-11">
          <Link href={lessonPlanSetupPath(school.slug)} data-testid="lesson-plans-setup-link">
            <SettingsIcon aria-hidden />
            {t("setup")}
          </Link>
        </Button>
      ) : null}
      {caps.canCreate && caps.timetableAvailable ? (
        <Button type="button" variant="outline" className="min-h-11" onClick={() => setDialog("week")} data-testid="lesson-plans-week">
          <CalendarPlusIcon aria-hidden />
          {t("planWeek")}
        </Button>
      ) : null}
      {caps.canCreate ? (
        <Button type="button" className="min-h-11" onClick={() => setDialog("new")} data-testid="lesson-plans-new">
          <PlusIcon aria-hidden />
          {t("newPlan")}
        </Button>
      ) : null}
      {dialog === "new" ? <NewPlanDialog onClose={() => setDialog(null)} /> : null}
      {dialog === "week" ? <WeekDialog onClose={() => setDialog(null)} /> : null}
    </>
  );
}

function Screens({ caps }: { caps: Capabilities }) {
  const t = useTranslations("school.lessonPlans.tabs");
  const tabs = plansTabs(caps);
  const first = tabs[0];
  if (!first) return null;
  return (
    <Tabs defaultValue={first}>
      <TabsList aria-label={t("label")} className="w-full justify-start overflow-x-auto group-data-[orientation=horizontal]/tabs:h-11">
        {tabs.map((tab) => (
          <TabsTrigger key={tab} value={tab} className="min-h-10 flex-none px-4" data-testid={`lesson-plans-tab-${tab}`}>
            {t(tab)}
          </TabsTrigger>
        ))}
      </TabsList>
      {tabs.map((tab) => (
        <TabsContent key={tab} value={tab} className="flex flex-col gap-4 pt-4">
          <PlanList tab={tab} caps={caps} />
        </TabsContent>
      ))}
    </Tabs>
  );
}

/** Filters are component state only; the address bar carries none of them. */
function PlanList({ tab, caps }: { tab: PlansTab; caps: Capabilities }) {
  const t = useTranslations("school.lessonPlans.list");
  const tl = useTranslations("school.lessonPlans.levels");
  const ts = useTranslations("school.lessonPlans.statuses");
  const [level, setLevel] = useState("");
  const [status, setStatus] = useState("");
  const [classId, setClassId] = useState("");
  const classes = useClassChoices(!caps.canReadAll);
  const queue = tab === "review";
  // A reviewer who is not allowed to read everything may be appointed over classes they do not teach: the classes of the plans
  // the API lists to them are offered too (only what the API named; nothing is guessed).
  const [seen, setSeen] = useState<ReadonlyMap<string, string>>(() => new Map());
  const { query, items } = usePlans({
    scope: TAB_SCOPE[tab],
    ...(level ? { planLevel: level as Level } : {}),
    ...(status && !queue ? { status: status as Status } : {}),
    ...(classId ? { classId } : {}),
  });
  const nextSeen = tab === "mine" ? seen : seenClasses(seen, items);
  if (nextSeen !== seen) setSeen(nextSeen);
  const filtered = !!(level || (status && !queue) || classId);

  return (
    <>
      <div className="grid gap-3 sm:grid-cols-3">
        <SelectField label={t("level")} value={level} onChange={setLevel} noneLabel={t("anyLevel")} options={LEVELS.map((value) => ({ value, label: tl(value) }))} />
        {queue ? null : (
          <SelectField label={t("status")} value={status} onChange={setStatus} noneLabel={t("anyStatus")} options={STATUSES.map((value) => ({ value, label: ts(value) }))} />
        )}
        <SelectField label={t("class")} value={classId} onChange={setClassId} noneLabel={t("anyClass")} options={classFilterOptions(classes.data ?? [], tab === "mine" ? new Map() : seen)} />
      </div>
      {query.isPending ? (
        <LoadingRows rows={4} />
      ) : query.isError && items.length === 0 ? (
        <ErrorNotice message={errorMessage(query.error, t("failed"))} onRetry={() => void query.refetch()} />
      ) : items.length === 0 ? (
        <EmptyNotice icon={queue ? ClipboardCheckIcon : NotebookPenIcon}>
          {filtered ? t("emptyFiltered") : queue ? t("emptyReview") : tab === "mine" ? (caps.canCreate ? t("emptyMineCreate") : t("emptyMine")) : t("emptyAll")}
        </EmptyNotice>
      ) : (
        <>
          <ul className="flex flex-col gap-2">
            {items.map((plan) => (
              <PlanRow key={plan.id} plan={plan} showOwner={tab !== "mine"} />
            ))}
          </ul>
          <LoadMore hasMore={!!query.hasNextPage} loading={query.isFetchingNextPage} onClick={() => void query.fetchNextPage()} />
        </>
      )}
    </>
  );
}

function PlanRow({ plan, showOwner }: { plan: PlanSummary; showOwner: boolean }) {
  const t = useTranslations("school.lessonPlans.list");
  const { school } = useSchool();
  const formatDate = useFormatDate();
  const formatInstant = useFormatInstant();
  const when = planWhen(plan);
  const facts = [
    plan.className,
    plan.subjectName,
    when ? (when.kind === "week" ? t("weekOf", { date: formatDate(when.date) }) : formatDate(when.date)) : null,
    showOwner && plan.ownerName ? t("by", { name: plan.ownerName }) : null,
  ].filter(Boolean);
  return (
    <li>
      <Link
        href={lessonPlanPath(school.slug, plan.id)}
        className="flex min-h-11 items-center gap-3 rounded-2xl border bg-card p-4 outline-none hover:bg-muted focus-visible:ring-[3px] focus-visible:ring-ring/50"
        data-testid="lesson-plan-row"
      >
        <span className="flex min-w-0 flex-1 flex-col gap-1">
          <span className="font-semibold break-words">{plan.title}</span>
          <span className="text-sm text-muted-foreground">{facts.join(" · ")}</span>
          <span className="flex flex-wrap items-center gap-2">
            <LevelBadge level={plan.planLevel} />
            <StatusBadge status={plan.status} />
            {plan.revision > 1 ? <span className="text-xs text-muted-foreground">{t("revision", { number: plan.revision })}</span> : null}
            <span className="text-xs text-muted-foreground">{t("updated", { time: formatInstant(plan.updatedAt) })}</span>
          </span>
        </span>
        <ChevronRightIcon aria-hidden className="size-5 shrink-0 text-muted-foreground" />
      </Link>
    </li>
  );
}
