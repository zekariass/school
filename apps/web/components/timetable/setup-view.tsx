"use client";

import { useTranslations } from "next-intl";
import { ErrorNotice, LoadingRows } from "@/components/console/states";
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs";
import type { Lookups } from "@/lib/timetable/lookups";
import { AvailabilityPanel } from "./availability-panel";
import { BellSchedules } from "./bell-schedules";
import { RequirementsPanel } from "./requirements-panel";
import { RoomsPanel } from "./rooms-panel";

/** Setup for managers: bell schedules and periods, rooms, and the weekly periods each class needs per subject. */
export function SetupView({
  lookups,
  pending,
  failed,
  onRetry,
  generatorEnabled = false,
}: {
  lookups: Lookups;
  pending: boolean;
  failed: boolean;
  onRetry: () => void;
  /** The teachers' unavailable periods are offered with the generator (they only matter to it). */
  generatorEnabled?: boolean;
}) {
  const t = useTranslations("school.timetable.setup");
  return (
    <Tabs defaultValue="bell">
      <TabsList className="w-full justify-start overflow-x-auto group-data-[orientation=horizontal]/tabs:h-11">
        <TabsTrigger value="bell" className="min-h-10 flex-none px-4">
          {t("bell")}
        </TabsTrigger>
        <TabsTrigger value="rooms" className="min-h-10 flex-none px-4">
          {t("rooms")}
        </TabsTrigger>
        <TabsTrigger value="requirements" className="min-h-10 flex-none px-4">
          {t("requirements")}
        </TabsTrigger>
        {generatorEnabled ? (
          <TabsTrigger value="availability" className="min-h-10 flex-none px-4">
            {t("availability")}
          </TabsTrigger>
        ) : null}
      </TabsList>
      <TabsContent value="bell" className="pt-4">
        <BellSchedules />
      </TabsContent>
      <TabsContent value="rooms" className="pt-4">
        <RoomsPanel />
      </TabsContent>
      <TabsContent value="requirements" className="pt-4">
        {pending ? <LoadingRows rows={3} /> : failed ? <ErrorNotice message={t("loadFailed")} onRetry={onRetry} /> : <RequirementsPanel lookups={lookups} />}
      </TabsContent>
      {generatorEnabled ? (
        <TabsContent value="availability" className="pt-4">
          {pending ? <LoadingRows rows={3} /> : failed ? <ErrorNotice message={t("loadFailed")} onRetry={onRetry} /> : <AvailabilityPanel lookups={lookups} />}
        </TabsContent>
      ) : null}
    </Tabs>
  );
}
