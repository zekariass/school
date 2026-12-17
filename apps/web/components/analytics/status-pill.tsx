import type { LucideIcon } from "lucide-react";
import { TILE_TONES } from "@/components/school/stat-tile";
import { cn } from "@/lib/utils";

const TONES = {
  good: TILE_TONES.meadow,
  warn: TILE_TONES.coral,
  quiet: "bg-muted text-muted-foreground",
} as const;

/** A verdict as an icon and words on a soft theme colour: the colour never carries the meaning alone. */
export function StatusPill({ icon: Icon, tone, children }: { icon: LucideIcon; tone: keyof typeof TONES; children: React.ReactNode }) {
  return (
    <span className={cn("inline-flex items-center gap-1.5 rounded-full px-2.5 py-1 text-xs font-semibold", TONES[tone])}>
      <Icon aria-hidden className="size-3.5 shrink-0" />
      {children}
    </span>
  );
}
