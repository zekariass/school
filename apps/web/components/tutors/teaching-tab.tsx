"use client";

import { useQuery } from "@tanstack/react-query";
import { fetchMyServices, tgk } from "@/lib/tutoring/queries";
import { TUTOR_GC_MS } from "@/lib/tutors/queries";
import type { TutorProfile } from "@/lib/tutors/types";
import { AvailabilityCard } from "./availability-card";
import { CurriculumCard } from "./curriculum-card";
import { PlacesCard } from "./places-card";
import { SettingsCard } from "./settings-card";
import { TimeOffCard } from "./time-off-card";

/**
 * The directory profile of a tutor (M26): how and whom they teach, areas, times (weekly pattern and time off) and levels. Once the
 * tutor has a service (the Services tab) how they teach and the rate follow their services, and the settings say so.
 */
export function TeachingTab({ profile }: { profile: TutorProfile }) {
  const services = useQuery({ queryKey: tgk.services, queryFn: fetchMyServices, gcTime: TUTOR_GC_MS, retry: false });
  const followsServices = (services.data?.services ?? []).length > 0;
  return (
    <div className="flex flex-col gap-6">
      <SettingsCard profile={profile} followsServices={followsServices} />
      <PlacesCard profile={profile} />
      <AvailabilityCard profile={profile} />
      <TimeOffCard profile={profile} />
      <CurriculumCard profile={profile} />
    </div>
  );
}
