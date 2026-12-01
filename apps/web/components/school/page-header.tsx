import type { LucideIcon } from "lucide-react";
import { cn } from "@/lib/utils";

/** Width of the admin pages: `wide` for lists, tables and overviews, `narrow` for forms and settings. Left-aligned, so every page starts at the same edge. */
const WIDTHS = { wide: "max-w-6xl", narrow: "max-w-4xl" } as const;

export function pageContainerClass(size: keyof typeof WIDTHS = "wide", className?: string) {
  return cn("flex w-full flex-col gap-6", WIDTHS[size], className);
}

export function PageContainer({
  size = "wide",
  className,
  children,
}: {
  size?: keyof typeof WIDTHS;
  className?: string;
  children: React.ReactNode;
}) {
  return <div className={pageContainerClass(size, className)}>{children}</div>;
}

/** Title, one line of help and the page's main actions; `icon` is the section's icon in a soft brand tile. */
export function PageHeader({
  title,
  description,
  actions,
  icon: Icon,
  className,
}: {
  title: string;
  description?: string;
  actions?: React.ReactNode;
  icon?: LucideIcon;
  className?: string;
}) {
  return (
    <div className={cn("flex flex-wrap items-start justify-between gap-3", className)}>
      <div className="flex min-w-0 items-start gap-3">
        {Icon ? (
          <span aria-hidden className="grid size-11 shrink-0 place-items-center rounded-2xl bg-accent text-accent-foreground">
            <Icon className="size-5 text-primary" />
          </span>
        ) : null}
        <div className="min-w-0">
          <h1 className="text-2xl font-bold">{title}</h1>
          {description ? <p className="text-muted-foreground">{description}</p> : null}
        </div>
      </div>
      {actions ? <div className="flex flex-wrap items-center gap-2">{actions}</div> : null}
    </div>
  );
}
