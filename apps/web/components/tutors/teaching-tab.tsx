"use client";

import type { TutorProfile } from "@/lib/tutors/types";
import { AvailabilityCard } from "./availability-card";
import { CurriculumCard } from "./curriculum-card";
import { PlacesCard } from "./places-card";
import { SettingsCard } from "./settings-card";

/** The directory profile of a tutor (M26): how and whom they teach, the informational rate, areas, times and levels. */
export function TeachingTab({ profile }: { profile: TutorProfile }) {
  return (
    <div className="flex flex-col gap-6">
      <SettingsCard profile={profile} />
      <PlacesCard profile={profile} />
      <AvailabilityCard profile={profile} />
      <CurriculumCard profile={profile} />
    </div>
  );
}
