import { ActivityIcon, BanknoteArrowDownIcon, BookOpenCheckIcon, CalendarCheckIcon, BuildingIcon, CircleDollarSignIcon, FlagIcon, GaugeIcon, GraduationCapIcon, LibraryIcon, LifeBuoyIcon, ListChecksIcon, MessageSquareTextIcon, MessageSquareWarningIcon, ScaleIcon, ScrollTextIcon, SchoolIcon, ShieldAlertIcon, ShieldCheckIcon, SlidersHorizontalIcon, StoreIcon, UserSearchIcon, type LucideIcon } from "lucide-react";
import type { SectionId } from "@/lib/console/permissions";

/** The icon of each console section, shared by the navigation, the overview and the page headers. */
export const SECTION_ICONS: Record<SectionId, LucideIcon> = {
  schools: SchoolIcon,
  organizations: BuildingIcon,
  featureFlags: FlagIcon,
  settings: SlidersHorizontalIcon,
  curriculum: BookOpenCheckIcon,
  questionBanks: LibraryIcon,
  audit: ScrollTextIcon,
  moderation: ShieldAlertIcon,
  safeguarding: ShieldCheckIcon,
  users: UserSearchIcon,
  tutors: GraduationCapIcon,
  tutorRequirements: ListChecksIcon,
  dataGovernance: ScaleIcon,
  support: LifeBuoyIcon,
  health: ActivityIcon,
  releaseGates: GaugeIcon,
  billing: CircleDollarSignIcon,
  sms: MessageSquareTextIcon,
  tutoringBookings: CalendarCheckIcon,
  tutoringGroupDisputes: MessageSquareWarningIcon,
  tutoringRefunds: BanknoteArrowDownIcon,
  marketplace: StoreIcon,
};

/** Soft tile colours per section (theme palette, light and dark). */
export const SECTION_TONES: Record<SectionId, string> = {
  schools: "bg-grape-100 text-grape-700 dark:bg-grape-900/60 dark:text-grape-200",
  organizations: "bg-sky-100 text-sky-700 dark:bg-sky-900/60 dark:text-sky-200",
  featureFlags: "bg-sunshine-100 text-sunshine-800 dark:bg-sunshine-900/60 dark:text-sunshine-200",
  settings: "bg-meadow-100 text-meadow-800 dark:bg-meadow-900/60 dark:text-meadow-200",
  curriculum: "bg-grape-100 text-grape-700 dark:bg-grape-900/60 dark:text-grape-200",
  questionBanks: "bg-sunshine-100 text-sunshine-800 dark:bg-sunshine-900/60 dark:text-sunshine-200",
  audit: "bg-slate-100 text-slate-700 dark:bg-slate-800 dark:text-slate-200",
  moderation: "bg-coral-100 text-coral-700 dark:bg-coral-900/60 dark:text-coral-200",
  safeguarding: "bg-coral-100 text-coral-700 dark:bg-coral-900/60 dark:text-coral-200",
  users: "bg-sky-100 text-sky-700 dark:bg-sky-900/60 dark:text-sky-200",
  tutors: "bg-sunshine-100 text-sunshine-800 dark:bg-sunshine-900/60 dark:text-sunshine-200",
  tutorRequirements: "bg-meadow-100 text-meadow-800 dark:bg-meadow-900/60 dark:text-meadow-200",
  dataGovernance: "bg-sky-100 text-sky-700 dark:bg-sky-900/60 dark:text-sky-200",
  support: "bg-meadow-100 text-meadow-800 dark:bg-meadow-900/60 dark:text-meadow-200",
  health: "bg-grape-100 text-grape-700 dark:bg-grape-900/60 dark:text-grape-200",
  releaseGates: "bg-sunshine-100 text-sunshine-800 dark:bg-sunshine-900/60 dark:text-sunshine-200",
  billing: "bg-meadow-100 text-meadow-800 dark:bg-meadow-900/60 dark:text-meadow-200",
  sms: "bg-sky-100 text-sky-700 dark:bg-sky-900/60 dark:text-sky-200",
  tutoringBookings: "bg-grape-100 text-grape-700 dark:bg-grape-900/60 dark:text-grape-200",
  tutoringGroupDisputes: "bg-coral-100 text-coral-700 dark:bg-coral-900/60 dark:text-coral-200",
  tutoringRefunds: "bg-coral-100 text-coral-700 dark:bg-coral-900/60 dark:text-coral-200",
  marketplace: "bg-sunshine-100 text-sunshine-800 dark:bg-sunshine-900/60 dark:text-sunshine-200",
};
