"use client";

import { InboxIcon, Loader2Icon, type LucideIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { Button } from "@/components/ui/button";
import { Skeleton } from "@/components/ui/skeleton";

export function LoadingRows({ rows = 4 }: { rows?: number }) {
  const t = useTranslations("common");
  return (
    <div className="flex flex-col gap-2">
      {/* The skeleton is for the eyes; a screen reader hears that the list is loading. */}
      <span role="status" className="sr-only">
        {t("loading")}
      </span>
      <div className="flex flex-col gap-2" aria-hidden>
        {Array.from({ length: rows }, (_, i) => (
          <Skeleton key={i} className="h-12 rounded-xl" />
        ))}
      </div>
    </div>
  );
}

export function ErrorNotice({ message, onRetry }: { message: string; onRetry?: () => void }) {
  const t = useTranslations("common");
  return (
    <div role="alert" className="flex flex-wrap items-center justify-between gap-3 rounded-xl bg-destructive/10 p-4 text-sm text-destructive">
      <p className="font-medium">{message}</p>
      {onRetry ? (
        <Button size="sm" variant="outline" onClick={onRetry}>
          {t("retry")}
        </Button>
      ) : null}
    </div>
  );
}

/** An empty list or a state with nothing to show: a soft icon tile, the sentence and, optionally, the one thing to do next. */
export function EmptyNotice({ children, icon: Icon = InboxIcon, action }: { children: React.ReactNode; icon?: LucideIcon; action?: React.ReactNode }) {
  return (
    <div role="status" className="flex flex-col items-center gap-3 rounded-3xl border border-dashed bg-card/50 px-6 py-10 text-center">
      <span aria-hidden className="grid size-14 place-items-center rounded-2xl bg-accent">
        <Icon className="size-7 text-primary" />
      </span>
      <p className="max-w-md text-muted-foreground">{children}</p>
      {action ? <div className="pt-1">{action}</div> : null}
    </div>
  );
}

/** "Load more" for keyset-paginated lists. */
export function LoadMore({
  hasMore,
  loading,
  onClick,
}: {
  hasMore: boolean;
  loading: boolean;
  onClick: () => void;
}) {
  const t = useTranslations("console");
  if (!hasMore) return null;
  return (
    <div className="flex justify-center pt-2">
      <Button variant="outline" onClick={onClick} disabled={loading}>
        {loading ? <Loader2Icon className="size-4 animate-spin" aria-hidden /> : null}
        {t("loadMore")}
      </Button>
    </div>
  );
}
