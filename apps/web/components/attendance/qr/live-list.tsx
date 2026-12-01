"use client";

import { ClockIcon, UserRoundXIcon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useEffect, useState } from "react";
import { StudentAvatar } from "@/components/school/student-avatar";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { activeEntries, arrivals, formatClockTime, isLate, liveCounts, newestFirst, type LiveEntry } from "@/lib/attendance/qr-live";
import { cn } from "@/lib/utils";

/** How long a new entry stays highlighted. */
const HIGHLIGHT_MS = 4_000;

/**
 * Who checked in, newest first, with the time and a LATE badge, and a button to take an entry off the roll. Names are
 * children's (or staff members') data: they come from the API and stay in memory. New check-ins are announced to
 * screen readers through a polite live region (not the list itself, so the whole list is never re-read), and are
 * highlighted for a moment. `entries` is the list after the first answer: what is already there at mount is not announced.
 */
export function LiveList({
  entries,
  timeZone,
  kind,
  disabled,
  onRemove,
}: {
  entries: readonly LiveEntry[];
  timeZone: string;
  kind: "class" | "staff";
  /** Removing is off once the session is closed. */
  disabled?: boolean;
  onRemove: (entry: LiveEntry) => void;
}) {
  const t = useTranslations("school.attendanceQr.live");
  const locale = useLocale();
  const [seen, setSeen] = useState(entries);
  const [announcement, setAnnouncement] = useState("");
  const [recent, setRecent] = useState<ReadonlySet<string>>(new Set());

  // Adjusting state while rendering: a changed list announces and highlights its new, still-active entries.
  if (seen !== entries) {
    const fresh = arrivals(seen, entries);
    setSeen(entries);
    if (fresh.length > 0) {
      setAnnouncement(fresh.map((e) => (isLate(e) ? t("arrivedLate", { name: e.displayName }) : t("arrived", { name: e.displayName }))).join(" "));
      setRecent(new Set(fresh.map((e) => e.checkinId)));
    }
  }

  useEffect(() => {
    if (recent.size === 0) return;
    const timer = setTimeout(() => setRecent(new Set()), HIGHLIGHT_MS);
    return () => clearTimeout(timer);
  }, [recent]);

  const counts = liveCounts(entries);
  const shown = newestFirst(activeEntries(entries));

  return (
    <section aria-labelledby="live-title" className="flex min-h-0 flex-col gap-3" data-testid="live-list">
      <div className="flex flex-wrap items-baseline justify-between gap-2">
        <h2 id="live-title" className="text-lg font-bold">
          {t("title")}
        </h2>
        <p className="text-sm font-semibold" data-testid="live-count">
          {kind === "class" ? t("countStudents", { count: counts.total }) : t("countStaff", { count: counts.total })}
          {counts.late > 0 ? ` · ${counts.late} ${t("late")}` : ""}
        </p>
      </div>
      <div role="status" aria-live="polite" className="sr-only" data-testid="live-announcement">
        {announcement}
      </div>
      {shown.length === 0 ? (
        <p className="rounded-xl border border-dashed p-6 text-center text-muted-foreground">{t("empty")}</p>
      ) : (
        <ul className="flex max-h-[60dvh] flex-col gap-2 overflow-y-auto pe-1" data-testid="live-entries">
          {shown.map((entry) => (
            <li
              key={entry.checkinId}
              data-testid={`live-entry-${entry.personId}`}
              className={cn("flex items-center gap-3 rounded-2xl border bg-card p-2.5 transition-colors", recent.has(entry.checkinId) && "border-primary bg-primary/10")}
            >
              <StudentAvatar id={entry.personId} name={entry.displayName} mediaId={entry.avatar?.id} size={40} />
              <div className="min-w-0 flex-1">
                <p className="font-semibold break-words">{entry.displayName}</p>
                <p className="flex flex-wrap items-center gap-x-2 gap-y-0.5 text-sm text-muted-foreground">
                  <span className="inline-flex items-center gap-1">
                    <ClockIcon className="size-3.5" aria-hidden />
                    {formatClockTime(entry.checkedInAt, timeZone, locale)}
                  </span>
                  {isLate(entry) ? (
                    <Badge variant="outline" className="border-warning/60 bg-warning/10 text-foreground" data-testid="late-badge">
                      {entry.minutesLate ? t("lateMinutes", { minutes: entry.minutesLate }) : t("late")}
                    </Badge>
                  ) : null}
                </p>
              </div>
              <Button
                variant="ghost"
                size="icon"
                className="size-11 shrink-0 text-muted-foreground hover:text-destructive"
                disabled={disabled}
                aria-label={t("removeLabel", { name: entry.displayName })}
                onClick={() => onRemove(entry)}
                data-testid={`live-remove-${entry.personId}`}
              >
                <UserRoundXIcon className="size-5" aria-hidden />
              </Button>
            </li>
          ))}
        </ul>
      )}
    </section>
  );
}
