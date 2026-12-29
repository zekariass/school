"use client";

import { PlusIcon, type LucideIcon } from "lucide-react";

/** The slim way into the composer at the top of a feed column: one rounded field, no card around it. */
export function ComposerEntry({ label, onClick, testId, icon: Icon = PlusIcon }: { label: string; onClick: () => void; testId: string; icon?: LucideIcon }) {
  return (
    <button
      type="button"
      onClick={onClick}
      data-testid={testId}
      className="flex min-h-12 w-full items-center gap-3 rounded-full border border-input bg-card px-2 text-start font-semibold text-muted-foreground hover:bg-raised focus-visible:ring-2 focus-visible:ring-ring focus-visible:outline-none"
    >
      <span aria-hidden className="grid size-8 shrink-0 place-items-center rounded-full bg-primary text-primary-foreground">
        <Icon className="size-4" />
      </span>
      {label}
    </button>
  );
}
