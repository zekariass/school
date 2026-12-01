import {
  BookOpenIcon,
  CalendarDaysIcon,
  CheckIcon,
  MicroscopeIcon,
  SproutIcon,
  UserRoundIcon,
  XIcon,
} from "lucide-react";
import { useTranslations } from "next-intl";
import { cn } from "@/lib/utils";

/**
 * Illustrations for the landing page: small mock-ups of the real screens, built from theme colours and icons. They are
 * decoration (hidden from assistive technology, the sections carry the meaning) and contain no real people or photos:
 * the people are colour tiles with an icon and the "photos" are flat tiles.
 */

const AVATAR_TONES = [
  "bg-coral-200 text-coral-800",
  "bg-sky-200 text-sky-800",
  "bg-sunshine-200 text-sunshine-800",
  "bg-meadow-200 text-meadow-800",
  "bg-grape-200 text-grape-800",
  "bg-coral-100 text-coral-700",
] as const;

export function MockAvatar({ index = 0, className }: { index?: number; className?: string }) {
  return (
    <span aria-hidden className={cn("grid size-10 shrink-0 place-items-center rounded-full", AVATAR_TONES[index % AVATAR_TONES.length], className)}>
      <UserRoundIcon className="size-5" />
    </span>
  );
}

/** A flat "photo": a coloured tile with a large icon. */
function PhotoTile({ tone, children, className }: { tone: string; children: React.ReactNode; className?: string }) {
  return <div className={cn("grid place-items-center rounded-2xl", tone, className)}>{children}</div>;
}

export function StoryMock({ className }: { className?: string }) {
  const t = useTranslations("marketing");
  return (
    <div aria-hidden className={cn("rounded-3xl border bg-card p-4 text-start text-card-foreground shadow-xl sm:p-5", className)}>
      <div className="flex items-center gap-3">
        <MockAvatar index={0} />
        <div className="min-w-0">
          <div className="flex flex-wrap items-center gap-2">
            <span className="font-bold">{t("mock.teacherName")}</span>
            <span className="rounded-full bg-accent px-2 py-0.5 text-xs font-semibold text-accent-foreground">{t("roles.teacher")}</span>
          </div>
          <div className="h-2 w-16 rounded-full bg-muted" />
        </div>
      </div>
      <p className="mt-3 font-bold">{t("mock.storyTitle")}</p>
      <p className="mt-1 text-sm text-muted-foreground">{t("mock.storyBody")}</p>
      <div className="mt-3 grid h-40 grid-cols-[1.4fr_1fr] grid-rows-2 gap-2 sm:h-48">
        <PhotoTile tone="row-span-2 bg-meadow-200 text-meadow-700">
          <SproutIcon className="size-16 sm:size-20" />
        </PhotoTile>
        <PhotoTile tone="bg-sky-200 text-sky-700">
          <MicroscopeIcon className="size-9" />
        </PhotoTile>
        <PhotoTile tone="bg-sunshine-200 text-sunshine-700">
          <BookOpenIcon className="size-9" />
        </PhotoTile>
      </div>
      <div className="mt-3 flex flex-wrap gap-2 text-sm font-semibold">
        {["❤️ 24", "👍 8", "👏 5", "⭐ 3"].map((reaction) => (
          <span key={reaction} className="rounded-full border bg-background px-3 py-1">
            {reaction}
          </span>
        ))}
      </div>
    </div>
  );
}

export function EventMock({ className }: { className?: string }) {
  const t = useTranslations("marketing");
  return (
    <div aria-hidden className={cn("flex items-center gap-3 rounded-2xl border bg-card p-3 text-start text-card-foreground shadow-lg", className)}>
      <span className="grid size-11 shrink-0 place-items-center rounded-xl bg-accent text-accent-foreground">
        <CalendarDaysIcon className="size-6" />
      </span>
      <div className="min-w-0">
        <p className="truncate text-sm font-bold">{t("mock.eventTitle")}</p>
        <p className="truncate text-xs text-muted-foreground">{t("mock.eventWhen")}</p>
      </div>
    </div>
  );
}

export function PointsBubble({ className }: { className?: string }) {
  const t = useTranslations("marketing");
  return (
    <div aria-hidden className={cn("flex items-center gap-2 rounded-full border bg-card py-1.5 pe-4 ps-1.5 text-card-foreground shadow-lg", className)}>
      <span className="grid size-9 place-items-center rounded-full bg-meadow-500 text-sm font-extrabold text-white">+1</span>
      <span className="text-sm font-bold">{t("mock.pointLabel")}</span>
    </div>
  );
}

export function MessageBubbles({ className, compact = false }: { className?: string; compact?: boolean }) {
  const t = useTranslations("marketing");
  return (
    <div aria-hidden className={cn("space-y-3 rounded-3xl border bg-card p-4 text-start text-card-foreground shadow-xl", compact && "space-y-2 p-3", className)}>
      {compact ? null : (
        <div className="flex items-center gap-3 border-b pb-3">
          <MockAvatar index={0} className="size-9" />
          <div className="min-w-0">
            <p className="truncate text-sm font-bold">{t("mock.teacherName")}</p>
            <p className="text-xs text-muted-foreground">{t("roles.teacher")}</p>
          </div>
        </div>
      )}
      <div className="flex gap-2">
        <MockAvatar index={0} className="size-8" />
        <p className="max-w-[85%] rounded-2xl rounded-ss-sm bg-muted px-3 py-2 text-sm">{t("mock.messageText")}</p>
      </div>
      <div className="flex justify-end">
        <p className="max-w-[85%] rounded-2xl rounded-se-sm bg-primary px-3 py-2 text-sm text-primary-foreground">{t("mock.reactionReply")}</p>
      </div>
    </div>
  );
}

export function CalendarMock({ className }: { className?: string }) {
  const t = useTranslations("marketing");
  const rows = [
    { day: "1", title: t("mock.eventTitle"), when: t("mock.eventWhen"), tone: "bg-accent text-accent-foreground" },
    { day: "5", title: t("mock.event2Title"), when: t("mock.event2When"), tone: "bg-sky-100 text-sky-800" },
    { day: "12", title: t("mock.event3Title"), when: t("mock.event3When"), tone: "bg-sunshine-100 text-sunshine-800" },
  ];
  return (
    <div aria-hidden className={cn("rounded-3xl border bg-card p-4 text-start text-card-foreground shadow-xl sm:p-5", className)}>
      <div className="mb-3 flex items-center gap-2 font-bold">
        <CalendarDaysIcon className="size-5 text-primary" />
        {t("mock.monthLabel")}
      </div>
      <ul className="divide-y">
        {rows.map((row) => (
          <li key={row.day} className="flex items-center gap-3 py-3">
            <span className={cn("grid size-12 shrink-0 place-items-center rounded-xl text-lg font-extrabold", row.tone)}>{row.day}</span>
            <div className="min-w-0">
              <p className="truncate text-sm font-bold">{row.title}</p>
              <p className="truncate text-xs text-muted-foreground">{row.when}</p>
            </div>
          </li>
        ))}
      </ul>
    </div>
  );
}

export function PointsMock({ className }: { className?: string }) {
  const t = useTranslations("marketing");
  const points = [3, 5, 2, 4, 1, 6];
  return (
    <div aria-hidden className={cn("rounded-3xl border bg-card p-4 text-card-foreground shadow-xl sm:p-5", className)}>
      <div className="mb-4 flex items-center justify-between">
        <span className="rounded-full bg-accent px-3 py-1 text-sm font-bold text-accent-foreground">{t("mock.classLabel")}</span>
        <PointsBubble className="shadow-sm" />
      </div>
      <div className="grid grid-cols-3 gap-3">
        {points.map((value, index) => (
          <div key={index} className="relative flex flex-col items-center gap-2 rounded-2xl bg-muted/60 p-3">
            <MockAvatar index={index} className="size-12" />
            <span className="h-2 w-12 rounded-full bg-muted-foreground/25" />
            <span className="absolute -end-1 -top-1 grid size-7 place-items-center rounded-full bg-meadow-500 text-xs font-extrabold text-white shadow">
              {value}
            </span>
          </div>
        ))}
      </div>
    </div>
  );
}

export function AttendanceMock({ className }: { className?: string }) {
  const t = useTranslations("marketing");
  const rows = [true, true, false, true, true];
  return (
    <div aria-hidden className={cn("rounded-3xl border bg-card p-4 text-card-foreground shadow-xl sm:p-5", className)}>
      <div className="mb-3 flex items-center justify-between">
        <span className="rounded-full bg-accent px-3 py-1 text-sm font-bold text-accent-foreground">{t("mock.classLabel")}</span>
        <span className="text-sm font-semibold text-muted-foreground">4 / 5</span>
      </div>
      <ul className="space-y-2">
        {rows.map((present, index) => (
          <li key={index} className="flex items-center gap-3 rounded-2xl bg-muted/60 p-2.5">
            <MockAvatar index={index + 2} className="size-9" />
            <span className="h-2.5 w-24 rounded-full bg-muted-foreground/25" />
            <span
              className={cn(
                "ms-auto inline-flex items-center gap-1 rounded-full px-3 py-1 text-xs font-bold",
                present ? "bg-meadow-100 text-meadow-800" : "bg-coral-100 text-coral-800",
              )}
            >
              {present ? <CheckIcon className="size-3.5" /> : <XIcon className="size-3.5" />}
              {present ? t("mock.presentLabel") : t("mock.absentLabel")}
            </span>
          </li>
        ))}
      </ul>
    </div>
  );
}
