"use client";

import { useQuery } from "@tanstack/react-query";
import { ArrowLeftIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { lazy, Suspense, useState } from "react";
import { ErrorNotice, LoadingRows } from "@/components/console/states";
import { Notice } from "@/components/ui/notice";
import { Tabs, TabsContent, TabsList } from "@/components/ui/tabs";
import { Link } from "@/i18n/navigation";
import { errorMessage } from "@/lib/console/errors";
import { classAttendanceAbilities } from "@/lib/attendance/access";
import { canOpenMasteryTab } from "@/lib/curriculum/mastery";
import { classPointsAbilities } from "@/lib/points/access";
import { classAbilities, toClassCard } from "@/lib/school/class-view";
import { fetchClass, sk } from "@/lib/school/queries";
import { ClassAbsencesTab } from "@/components/attendance/class-absences-tab";
import { ClassAttendanceTab } from "@/components/attendance/class-attendance-tab";
import { ClassAssignmentsTab, useAssignmentsTab } from "@/components/assignments/class-assignments-tab";
import { ClassMasteryTab } from "@/components/curriculum/class-mastery-tab";
import { useCurriculumCapabilities } from "@/components/curriculum/use-curriculum";
import { useGradesTab } from "@/components/grading/use-grading";
import { ClassFeedTab } from "@/components/feed/class-feed-tab";
import { ClassPointsTab } from "@/components/points/class-points-tab";
import { ClassToolkitTab } from "@/components/points/toolkit/class-toolkit-tab";
import { ClassBanner } from "./class-banner";
import { ClassCodesTab } from "./class-codes";
import { ClassConsentTab } from "./consent-views";
import { ClassGroupsTab } from "./class-groups";
import { ClassRosterTab } from "./class-roster";
import { ClassSettingsTab } from "./class-settings";
import { ClassTabTrigger } from "./class-tabs";
import { pageContainerClass } from "./page-header";
import { ClassTeachersTab } from "./class-teachers";
import { useSchool } from "./school-context";

// The portfolio and grades screens are loaded when their tab is opened, so the class page does not carry them at first load (payload budget).
const ClassPortfolioTab = lazy(() => import("@/components/portfolio/class-portfolio-tab").then((m) => ({ default: m.ClassPortfolioTab })));
const ClassGradesTab = lazy(() => import("@/components/grading/class-grades-tab").then((m) => ({ default: m.ClassGradesTab })));

/** `initialTab` comes from `?tab=` (a notification opens the absence inbox); it applies only when the caller may see that tab. */
export function ClassDetail({ classId, initialTab, initialDate, initialSlot }: { classId: string; initialTab?: string; initialDate?: string; initialSlot?: string }) {
  const t = useTranslations("school.classDetail");
  const { school, permissions } = useSchool();
  const [tab, setTab] = useState<string | null>(initialTab ?? null);
  // The roll is mounted when first opened and then kept (hidden) so unsaved marks survive a tab switch.
  const [rollOpened, setRollOpened] = useState(false);
  const cls = useQuery({ queryKey: sk.classOne(school.id, classId), queryFn: () => fetchClass(school.id, classId) });
  // The Assignments tab exists only where the API says the school has assignments on (a 403 `assignments.feature_disabled` hides it).
  const assignmentsOn = useAssignmentsTab(school.id, classId);
  // The Curriculum tab (mastery) exists for the class's teachers where the school has the curriculum on (its capabilities say so).
  const curriculumCaps = useCurriculumCapabilities(school.id, cls.data?.myMembership === "TEACHER");
  const curriculumOn = canOpenMasteryTab(cls.data?.myMembership, curriculumCaps.data?.enabled === true && curriculumCaps.data.canBrowse);
  // The Grades tab likewise exists only where the API says the school has grading on (a 403 `grading.feature_disabled` hides it).
  const gradesOn = useGradesTab(school.id, classId);

  if (cls.isPending) return <LoadingRows rows={4} />;
  if (cls.isError) {
    return (
      <div className={pageContainerClass("narrow")}>
        <BackLink />
        <ErrorNotice message={errorMessage(cls.error, t("loadFailed"))} onRetry={() => void cls.refetch()} />
      </div>
    );
  }
  const data = cls.data;
  const card = toClassCard(data);
  const abilities = classAbilities(data, permissions);
  const points = classPointsAbilities(data, permissions);
  const attendance = classAttendanceAbilities(data, permissions);
  const available = new Set<string>([
    "feed",
    "portfolio",
    ...(assignmentsOn ? ["assignments"] : []),
    ...(curriculumOn ? ["curriculum"] : []),
    ...(gradesOn ? ["grades"] : []),
    ...(points.canUse ? ["points", "toolkit"] : []),
    ...(attendance.canView ? ["attendance", "absences"] : []),
    "roster",
    "teachers",
    ...(abilities.canTeach ? ["groups", "codes", "consent"] : []),
    ...(abilities.canLead ? ["settings"] : []),
  ]);
  const active = tab && available.has(tab) ? tab : points.canUse ? "points" : "roster";

  return (
    <div className={pageContainerClass("wide")}>
      <ClassBanner
        card={card}
        backHref={`/s/${encodeURIComponent(school.slug)}/classes`}
        backLabel={t("back")}
        studentsLabel={t("students", { count: data.studentCount })}
        archivedLabel={t("archived")}
      />

      {card.archived ? (
        <Notice tone="neutral" role="status">
          {t("archivedNote")}
        </Notice>
      ) : null}

      <Tabs
        className="gap-0"
        value={active}
        onValueChange={(next) => {
          if (active === "attendance") setRollOpened(true);
          setTab(next);
        }}
      >
        <TabsList
          variant="line"
          aria-label={t("tabsLabel")}
          className="w-full justify-start gap-0 overflow-x-auto rounded-none border-b p-0 group-data-[orientation=horizontal]/tabs:h-12"
        >
          {points.canUse ? <ClassTabTrigger id="points" label={t("tabs.points")} testId="tab-points" /> : null}
          {points.canUse ? <ClassTabTrigger id="toolkit" label={t("tabs.toolkit")} testId="tab-toolkit" /> : null}
          {attendance.canView ? <ClassTabTrigger id="attendance" label={t("tabs.attendance")} testId="tab-attendance" /> : null}
          {attendance.canView ? <ClassTabTrigger id="absences" label={t("tabs.absences")} testId="tab-absences" /> : null}
          <ClassTabTrigger id="feed" label={t("tabs.feed")} testId="tab-feed" />
          <ClassTabTrigger id="portfolio" label={t("tabs.portfolio")} testId="tab-portfolio" />
          {assignmentsOn ? <ClassTabTrigger id="assignments" label={t("tabs.assignments")} testId="tab-assignments" /> : null}
          {curriculumOn ? <ClassTabTrigger id="curriculum" label={t("tabs.curriculum")} testId="tab-curriculum" /> : null}
          {gradesOn ? <ClassTabTrigger id="grades" label={t("tabs.grades")} testId="tab-grades" /> : null}
          <ClassTabTrigger id="roster" label={t("tabs.roster")} />
          <ClassTabTrigger id="teachers" label={t("tabs.teachers")} />
          {abilities.canTeach ? <ClassTabTrigger id="groups" label={t("tabs.groups")} /> : null}
          {abilities.canTeach ? <ClassTabTrigger id="codes" label={t("tabs.codes")} /> : null}
          {abilities.canTeach ? <ClassTabTrigger id="consent" label={t("tabs.consent")} /> : null}
          {abilities.canLead ? <ClassTabTrigger id="settings" label={t("tabs.settings")} /> : null}
        </TabsList>
        <TabsContent value="feed" className="pt-4">
          <ClassFeedTab cls={data} />
        </TabsContent>
        {points.canUse ? (
          <TabsContent value="points" className="pt-4">
            <ClassPointsTab cls={data} />
          </TabsContent>
        ) : null}
        {points.canUse ? (
          <TabsContent value="toolkit" className="pt-4">
            <ClassToolkitTab cls={data} />
          </TabsContent>
        ) : null}
        {attendance.canView ? (
          <TabsContent value="attendance" forceMount className="pt-4 data-[state=inactive]:hidden">
            {active === "attendance" || rollOpened ? <ClassAttendanceTab cls={data} initialDate={initialDate} initialSlot={initialSlot} /> : null}
          </TabsContent>
        ) : null}
        {attendance.canView ? (
          <TabsContent value="absences" className="pt-4">
            <ClassAbsencesTab cls={data} />
          </TabsContent>
        ) : null}
        <TabsContent value="portfolio" className="pt-4">
          <Suspense fallback={<LoadingRows rows={3} />}>
            <ClassPortfolioTab classId={classId} />
          </Suspense>
        </TabsContent>
        {assignmentsOn ? (
          <TabsContent value="assignments" className="pt-4">
            <ClassAssignmentsTab classId={classId} subjectIds={data.subjectIds} membership={data} />
          </TabsContent>
        ) : null}
        {gradesOn ? (
          <TabsContent value="grades" className="pt-4">
            <Suspense fallback={<LoadingRows rows={3} />}>
              <ClassGradesTab cls={data} />
            </Suspense>
          </TabsContent>
        ) : null}
        {curriculumOn ? (
          <TabsContent value="curriculum" className="pt-4">
            <ClassMasteryTab cls={data} />
          </TabsContent>
        ) : null}
        <TabsContent value="roster" className="pt-4">
          <ClassRosterTab cls={data} abilities={abilities} />
        </TabsContent>
        <TabsContent value="teachers" className="pt-4">
          <ClassTeachersTab cls={data} abilities={abilities} />
        </TabsContent>
        {abilities.canTeach ? (
          <TabsContent value="groups" className="pt-4">
            <ClassGroupsTab cls={data} />
          </TabsContent>
        ) : null}
        {abilities.canTeach ? (
          <TabsContent value="codes" className="pt-4">
            <ClassCodesTab cls={data} />
          </TabsContent>
        ) : null}
        {abilities.canTeach ? (
          <TabsContent value="consent" className="pt-4">
            <ClassConsentTab cls={data} />
          </TabsContent>
        ) : null}
        {abilities.canLead ? (
          <TabsContent value="settings" className="pt-4">
            <ClassSettingsTab cls={data} abilities={abilities} />
          </TabsContent>
        ) : null}
      </Tabs>
    </div>
  );
}

function BackLink() {
  const t = useTranslations("school.classDetail");
  const { school } = useSchool();
  return (
    <Link
      href={`/s/${encodeURIComponent(school.slug)}/classes`}
      className="inline-flex min-h-11 items-center gap-2 self-start text-sm font-semibold text-brand hover:underline"
    >
      <ArrowLeftIcon className="size-4 rtl:rotate-180" aria-hidden />
      {t("back")}
    </Link>
  );
}
