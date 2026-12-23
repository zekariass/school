"use client";

import { InfoIcon, MegaphoneIcon, ShieldAlertIcon, SirenIcon, StarIcon, type LucideIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { Badge } from "@/components/ui/badge";
import { TILE_TONES } from "@/components/school/stat-tile";
import type { AnnouncementType } from "@/lib/announcements/view";
import { cn } from "@/lib/utils";

const ICONS: Record<AnnouncementType, LucideIcon> = {
  NORMAL: InfoIcon,
  IMPORTANT: StarIcon,
  URGENT: SirenIcon,
  SAFETY: ShieldAlertIcon,
};

const VARIANTS: Record<AnnouncementType, "secondary" | "warning" | "destructive"> = {
  NORMAL: "secondary",
  IMPORTANT: "warning",
  URGENT: "destructive",
  SAFETY: "destructive",
};

const TILE_ICONS: Record<AnnouncementType, LucideIcon> = {
  NORMAL: MegaphoneIcon,
  IMPORTANT: StarIcon,
  URGENT: SirenIcon,
  SAFETY: ShieldAlertIcon,
};

const TILE_COLORS: Record<AnnouncementType, string> = {
  NORMAL: TILE_TONES.grape,
  IMPORTANT: TILE_TONES.sunshine,
  URGENT: TILE_TONES.coral,
  SAFETY: TILE_TONES.coral,
};

/** A soft icon tile in the colour of the announcement's type: decoration at the start of a row or a page (the type is named by `TypeBadge`). */
export function TypeTile({ type, size = "md", className }: { type: AnnouncementType; size?: "md" | "lg"; className?: string }) {
  const Icon = TILE_ICONS[type];
  return (
    <span aria-hidden className={cn("grid shrink-0 place-items-center", size === "lg" ? "size-14 rounded-lg" : "size-11 rounded-md", TILE_COLORS[type], className)}>
      <Icon className={size === "lg" ? "size-7" : "size-5"} />
    </span>
  );
}

/**
 * The type of an announcement as an icon and a word, so it never depends on colour alone. Urgent and safety are the
 * strong ones; a normal announcement shows nothing unless `showNormal` is set.
 */
export function TypeBadge({ type, showNormal = false, className }: { type: AnnouncementType; showNormal?: boolean; className?: string }) {
  const t = useTranslations("school.announcements.types");
  if (type === "NORMAL" && !showNormal) return null;
  const Icon = ICONS[type];
  return (
    <Badge variant={VARIANTS[type]} className={cn("gap-1 before:hidden", className)} data-testid={`type-${type}`}>
      <Icon className="size-3.5" aria-hidden />
      {t(type)}
    </Badge>
  );
}
