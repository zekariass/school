import type { LucideIcon } from "lucide-react";
import { Card, CardContent } from "@/components/ui/card";
import { cn } from "@/lib/utils";

/** The soft colours a tile or icon chip can take: the soft tone fills and their text tones of the theme (they follow light and dark by themselves). `grape` is the brand. */
export const TILE_TONES = {
  grape: "bg-primary-soft text-brand",
  sky: "bg-info-soft text-info",
  sunshine: "bg-warning-soft text-warning",
  meadow: "bg-success-soft text-success",
  coral: "bg-danger-soft text-destructive",
} as const;
export type TileTone = keyof typeof TILE_TONES;

/** One number with its label and an icon chip: the summary row above a report. An overline label over the numeral, flat on a surface. */
export function StatTile({
  icon: Icon,
  tone = "grape",
  value,
  label,
  testId,
}: {
  icon: LucideIcon;
  tone?: TileTone;
  value: React.ReactNode;
  label: string;
  testId?: string;
}) {
  return (
    <Card>
      <CardContent className="flex items-center gap-3 px-4 py-1">
        <span aria-hidden className={cn("grid size-10 shrink-0 place-items-center rounded-md", TILE_TONES[tone])}>
          <Icon className="size-5" />
        </span>
        <span className="flex min-w-0 flex-col">
          <span className="truncate text-overline uppercase text-muted-foreground">{label}</span>
          <span className="truncate font-heading text-numeral tabular-nums" data-testid={testId}>
            {value}
          </span>
        </span>
      </CardContent>
    </Card>
  );
}
