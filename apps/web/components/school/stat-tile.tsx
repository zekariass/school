import type { LucideIcon } from "lucide-react";
import { Card, CardContent } from "@/components/ui/card";
import { cn } from "@/lib/utils";

/** The soft colours a tile or icon chip can take (theme palette, light and dark). */
export const TILE_TONES = {
  grape: "bg-grape-100 text-grape-700 dark:bg-grape-900/60 dark:text-grape-200",
  sky: "bg-sky-100 text-sky-700 dark:bg-sky-900/60 dark:text-sky-200",
  sunshine: "bg-sunshine-100 text-sunshine-800 dark:bg-sunshine-900/60 dark:text-sunshine-200",
  meadow: "bg-meadow-100 text-meadow-800 dark:bg-meadow-900/60 dark:text-meadow-200",
  coral: "bg-coral-100 text-coral-700 dark:bg-coral-900/60 dark:text-coral-200",
} as const;
export type TileTone = keyof typeof TILE_TONES;

/** One number with its label and an icon chip: the summary row above a report. */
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
    <Card className="shadow-sm">
      <CardContent className="flex items-center gap-3 px-4 py-4">
        <span aria-hidden className={cn("grid size-11 shrink-0 place-items-center rounded-xl", TILE_TONES[tone])}>
          <Icon className="size-5" />
        </span>
        <span className="flex min-w-0 flex-col">
          <span className="truncate text-2xl font-extrabold tabular-nums" data-testid={testId}>
            {value}
          </span>
          <span className="truncate text-sm font-semibold text-muted-foreground">{label}</span>
        </span>
      </CardContent>
    </Card>
  );
}
