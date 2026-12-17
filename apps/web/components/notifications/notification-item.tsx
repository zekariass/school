"use client";

import { useLocale } from "next-intl";
import { useEffect, useState } from "react";
import { useQuery } from "@tanstack/react-query";
import { schoolLabelOf, schoolLabelsFor } from "@school/validation/school-labels";
import { getBrowserApi } from "@/lib/api-client";
import { unwrap } from "@/lib/api-error";
import { cn } from "@/lib/utils";
import { formatRelativeTime } from "@/lib/notifications/relative-time";
import type { NotificationItem } from "@/lib/notifications/types";

/** "now" for relative times, refreshed every minute so "2 minutes ago" does not go stale. */
function useNow() {
  const [now, setNow] = useState(() => new Date());
  useEffect(() => {
    const id = setInterval(() => setNow(new Date()), 60_000);
    return () => clearInterval(id);
  }, []);
  return now;
}

/**
 * School names for a person of several schools (empty for one school). Reads the cached `/me` shared with the rest of the app:
 * one request for all items, memory only; until it arrives nothing is labelled.
 */
function useSchoolLabels() {
  const me = useQuery({
    queryKey: ["me"] as const,
    queryFn: async () => unwrap(await getBrowserApi().GET("/api/v1/me")),
    staleTime: 5 * 60_000,
    retry: false,
  }).data;
  return schoolLabelsFor(me);
}

/** Title, body, relative time and an unread dot. The caller wraps it in the right control. */
export function NotificationContent({ item, className }: { item: NotificationItem; className?: string }) {
  const locale = useLocale();
  const now = useNow();
  const unread = !item.readAt;
  const school = schoolLabelOf(useSchoolLabels(), item.schoolId);
  return (
    <span className={cn("flex min-w-0 items-start gap-3 text-start", className)}>
      <span
        aria-hidden
        className={cn("mt-2 size-2.5 shrink-0 rounded-full", unread ? "bg-primary" : "bg-transparent")}
      />
      <span className="flex min-w-0 flex-1 flex-col gap-0.5">
        <span className={cn("truncate text-sm", unread ? "font-semibold" : "font-medium")}>{item.title}</span>
        {item.body ? <span className="line-clamp-2 text-sm text-muted-foreground">{item.body}</span> : null}
        {school ? <span className="truncate text-xs font-medium text-muted-foreground">{school}</span> : null}
        <time dateTime={item.createdAt} className="text-xs text-muted-foreground">
          {formatRelativeTime(item.createdAt, now, locale)}
        </time>
      </span>
    </span>
  );
}
