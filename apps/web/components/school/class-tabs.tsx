import {
  ClipboardCheckIcon,
  GraduationCapIcon,
  GaugeIcon,
  ImagesIcon,
  KeyRoundIcon,
  LayersIcon,
  NotebookPenIcon,
  PaletteIcon,
  SettingsIcon,
  ShieldCheckIcon,
  TrophyIcon,
  UserRoundXIcon,
  UsersIcon,
  WrenchIcon,
  type LucideIcon,
} from "lucide-react";
import { TabsTrigger } from "@/components/ui/tabs";

export type ClassTabId = "points" | "toolkit" | "attendance" | "absences" | "feed" | "portfolio" | "assignments" | "grades" | "curriculum" | "roster" | "teachers" | "groups" | "codes" | "consent" | "settings";

const ICONS: Record<ClassTabId, LucideIcon> = {
  points: TrophyIcon,
  toolkit: WrenchIcon,
  attendance: ClipboardCheckIcon,
  absences: UserRoundXIcon,
  feed: ImagesIcon,
  portfolio: PaletteIcon,
  assignments: NotebookPenIcon,
  grades: GraduationCapIcon,
  curriculum: GaugeIcon,
  roster: UsersIcon,
  teachers: UsersIcon,
  groups: LayersIcon,
  codes: KeyRoundIcon,
  consent: ShieldCheckIcon,
  settings: SettingsIcon,
};

/**
 * One tab of the class page, in the same line style as the feed tabs: an icon, a label and a 2 px primary underline and a bold label on
 * the active one (its icon turns brand). The row scrolls sideways when the class has more tabs than the screen has room for; each tab is at
 * least 44 px tall.
 */
export function ClassTabTrigger({ id, label, testId }: { id: ClassTabId; label: string; testId?: string }) {
  const Icon = ICONS[id];
  return (
    <TabsTrigger
      value={id}
      data-testid={testId}
      className="h-12 min-h-11 flex-none gap-2 rounded-none px-3.5 text-callout data-[state=active]:[&_svg]:text-brand md:text-base"
    >
      <Icon aria-hidden />
      {label}
    </TabsTrigger>
  );
}
