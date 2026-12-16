"use client";

import { CalendarClockIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { pageContainerClass, PageHeader } from "@/components/school/page-header";
import { useSchool } from "@/components/school/school-context";
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs";
import { defaultTab, timetableTabs, type TimetableTab } from "@/lib/timetable/access";
import { startDate } from "@/lib/timetable/week";
import { OverridesView } from "./overrides-view";
import { SetupView } from "./setup-view";
import { TimetableGate } from "./timetable-gate";
import { useLookups, useToday } from "./use-timetable";
import { VersionsView } from "./versions-view";
import { ClassWeek, MyLessons, RoomWeek, TeacherWeek } from "./week-screens";
import type { Capabilities } from "@/lib/timetable/queries";

/**
 * The timetable of a school workspace. Everyone the API lets in reads their own lessons and a class's week; the people who
 * build the timetable (the API's `canManage`) also get the teacher and room weeks, the changes to single lessons, the
 * versions with the grid builder, and the setup. The feature ships off: until the school has it, there is an explanation
 * and nothing else.
 */
export function TimetableView({ initialDate }: { initialDate?: string | null }) {
  const t = useTranslations("school.timetable");
  return (
    <div className={pageContainerClass("wide")}>
      <PageHeader icon={CalendarClockIcon} title={t("page.title")} description={t("page.subtitle")} />
      <TimetableGate>{(caps) => <Screens caps={caps} initialDate={initialDate ?? null} />}</TimetableGate>
    </div>
  );
}

function Screens({ caps, initialDate }: { caps: Capabilities; initialDate: string | null }) {
  const t = useTranslations("school.timetable.tabs");
  const { school, isTeacher } = useSchool();
  const today = useToday(caps.timeZone);
  const start = startDate(initialDate, caps.timeZone, new Date());
  const { lookups, names, pending, failed, refetch } = useLookups(caps.canManage);
  const tabs = timetableTabs(caps);
  const first = defaultTab(caps, isTeacher);
  if (!first) return null;
  const label = (tab: TimetableTab) => t(tab);

  return (
    <Tabs defaultValue={first}>
      <TabsList className="w-full justify-start overflow-x-auto group-data-[orientation=horizontal]/tabs:h-11">
        {tabs.map((tab) => (
          <TabsTrigger key={tab} value={tab} className="min-h-10 flex-none px-4" data-testid={`tab-${tab}`}>
            {label(tab)}
          </TabsTrigger>
        ))}
      </TabsList>
      <TabsContent value="my" className="pt-4">
        <MyLessons schoolId={school.id} initialDate={start} today={today} timeZone={caps.timeZone} />
      </TabsContent>
      <TabsContent value="class" className="pt-4">
        <ClassWeek initialDate={start} today={today} timeZone={caps.timeZone} canManage={caps.canManage} lookups={lookups} />
      </TabsContent>
      {caps.canManage ? (
        <>
          <TabsContent value="teachers" className="pt-4">
            <TeacherWeek initialDate={start} today={today} timeZone={caps.timeZone} lookups={lookups} />
          </TabsContent>
          <TabsContent value="rooms" className="pt-4">
            <RoomWeek initialDate={start} today={today} timeZone={caps.timeZone} lookups={lookups} />
          </TabsContent>
          <TabsContent value="changes" className="pt-4">
            <OverridesView lookups={lookups} names={names} today={today} />
          </TabsContent>
          <TabsContent value="versions" className="pt-4">
            <VersionsView />
          </TabsContent>
          <TabsContent value="setup" className="pt-4">
            <SetupView lookups={lookups} pending={pending} failed={failed} onRetry={refetch} generatorEnabled={caps.generatorEnabled} />
          </TabsContent>
        </>
      ) : null}
    </Tabs>
  );
}
