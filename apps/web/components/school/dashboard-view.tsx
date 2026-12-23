"use client";

import { useQuery } from "@tanstack/react-query";
import { ArrowRightIcon, CheckCircle2Icon, CircleIcon, ClipboardCheckIcon, FileUpIcon, MegaphoneIcon, UserPlusIcon, type LucideIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import { Link } from "@/i18n/navigation";
import { errorMessage } from "@/lib/console/errors";
import { SP } from "@/lib/school/access";
import { buildChecklist } from "@/lib/school/checklist";
import { fetchClasses, fetchSummary, sk } from "@/lib/school/queries";
import { ClassCard } from "./class-card";
import { TILE_TONES } from "./stat-tile";
import { useSchool } from "./school-context";
import { EmptyNotice, ErrorNotice, LoadingRows } from "@/components/console/states";
import { Skeleton } from "@/components/ui/skeleton";
import { cn } from "@/lib/utils";

/** Counts and a setup checklist for administrators; "My classes" for teachers. */
export function DashboardView() {
  const { permissions, isTeacher } = useSchool();
  const canSummary = permissions.has(SP.read);
  const isClassAdmin = permissions.has(SP.classManage);
  return (
    <div className="flex flex-col gap-6">
      {canSummary ? <AdminOverview /> : null}
      {isTeacher && !isClassAdmin ? <MyClasses /> : null}
    </div>
  );
}

function AdminOverview() {
  const t = useTranslations("school.dashboard");
  const { school, permissions } = useSchool();
  const summary = useQuery({ queryKey: sk.summary(school.id), queryFn: () => fetchSummary(school.id) });

  if (summary.isPending) {
    return (
      <div className="grid gap-4 sm:grid-cols-3" aria-hidden>
        {[0, 1, 2].map((i) => (
          <Skeleton key={i} className="h-24 rounded-lg" />
        ))}
      </div>
    );
  }
  if (summary.isError) {
    return (
      <ErrorNotice
        message={errorMessage(summary.error, t("loadFailed"))}
        onRetry={() => void summary.refetch()}
      />
    );
  }
  const counts = summary.data;
  const base = `/s/${encodeURIComponent(school.slug)}`;
  const stats: { id: string; label: string; value: number; href: string | null }[] = [
    { id: "students", label: t("students"), value: counts.students, href: permissions.has(SP.students) ? `${base}/students` : null },
    { id: "teachers", label: t("teachers"), value: counts.teachers, href: permissions.has(SP.staff) ? `${base}/teachers` : null },
    { id: "classes", label: t("classes"), value: counts.classes, href: permissions.has(SP.classManage) ? `${base}/classes` : null },
  ];
  const quick = quickActions(base, permissions);
  const checklist = buildChecklist(counts);
  const done = checklist.filter((c) => c.done).length;
  const complete = done === checklist.length;

  return (
    <>
      <div className="grid grid-cols-3 gap-3 sm:gap-4">
        {stats.map((s) => {
          const body = (
            <Card className="h-full gap-1 py-4 transition-colors group-hover:border-border-strong">
              <CardContent className="flex min-w-0 flex-col gap-1 px-4">
                <span className="truncate text-overline uppercase text-muted-foreground">{s.label}</span>
                <span className="font-heading text-numeral tabular-nums" data-testid={`stat-${s.id}`}>
                  {s.value}
                </span>
              </CardContent>
            </Card>
          );
          return s.href ? (
            <Link key={s.id} href={s.href} className="group rounded-lg focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2 focus-visible:outline-none">
              {body}
            </Link>
          ) : (
            <div key={s.id}>{body}</div>
          );
        })}
      </div>

      {quick.length ? (
        <section aria-labelledby="quick-heading" className="flex flex-col gap-3">
          <div className="flex items-center gap-4">
            <h2 id="quick-heading" className="text-overline uppercase text-muted-foreground">
              {t("quickTitle")}
            </h2>
            <span aria-hidden className="h-px flex-1 bg-border" />
          </div>
          <ul className="grid gap-3 sm:grid-cols-2 lg:grid-cols-4">
            {quick.map((q) => (
              <li key={q.id}>
                <Link
                  href={q.href}
                  className="group flex min-h-16 items-center gap-3 rounded-lg border bg-card p-3 transition-colors outline-none hover:border-border-strong focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2"
                >
                  <span aria-hidden className={cn("grid size-10 shrink-0 place-items-center rounded-md", q.tone)}>
                    <q.icon className="size-5" />
                  </span>
                  <span className="min-w-0 flex-1 font-semibold">{t(`quick.${q.id}`)}</span>
                  <ArrowRightIcon aria-hidden className="size-4 shrink-0 text-muted-foreground rtl:rotate-180" />
                </Link>
              </li>
            ))}
          </ul>
        </section>
      ) : null}

      {complete ? (
        <Card className="border-transparent bg-success-soft" data-testid="setup-complete">
          <CardContent className="flex items-center gap-3 py-4">
            <CheckCircle2Icon aria-hidden className="size-6 shrink-0 text-success" />
            <span className="font-heading text-heading">{t("setupComplete")}</span>
          </CardContent>
        </Card>
      ) : (
        <Card>
          <CardHeader>
            <CardTitle className="flex items-center justify-between gap-2 font-heading text-heading">
              {t("checklistTitle")}
              <span className="text-callout font-normal text-muted-foreground">
                {t("checklistProgress", { done, total: checklist.length })}
              </span>
            </CardTitle>
            <div
              role="progressbar"
              aria-label={t("checklistTitle")}
              aria-valuemin={0}
              aria-valuemax={checklist.length}
              aria-valuenow={done}
              className="h-2 overflow-hidden rounded-sm bg-pressed"
            >
              <div className="h-full rounded-sm bg-primary motion-safe:transition-all" style={{ width: `${(done / checklist.length) * 100}%` }} />
            </div>
          </CardHeader>
          <CardContent>
            <ul className="flex flex-col gap-1">
              {checklist.map((item) => {
                const href = checklistHref(item.id, base, permissions);
                const row = (
                  <span className="flex min-h-12 items-center gap-3 rounded-md px-2 py-1.5">
                    {item.done ? (
                      <CheckCircle2Icon className="size-5 shrink-0 text-success" aria-hidden />
                    ) : (
                      <CircleIcon className="size-5 shrink-0 text-muted-foreground" aria-hidden />
                    )}
                    <span className={item.done ? "text-muted-foreground line-through" : "font-semibold"}>
                      {t(`items.${item.id}`)}
                    </span>
                    <span className="sr-only">{item.done ? t("done") : t("todo")}</span>
                  </span>
                );
                return (
                  <li key={item.id}>
                    {href && !item.done ? (
                      <Link href={href} className="block rounded-md hover:bg-raised focus-visible:ring-2 focus-visible:ring-ring focus-visible:outline-none">
                        {row}
                      </Link>
                    ) : (
                      row
                    )}
                  </li>
                );
              })}
            </ul>
          </CardContent>
        </Card>
      )}
    </>
  );
}

/** Doors to the things an administrator does most; each appears only with its permission (the API still decides on every page). */
export function quickActions(base: string, permissions: ReadonlySet<string>) {
  const all: { id: "attendance" | "announce" | "addStudent" | "import"; href: string; icon: LucideIcon; tone: string; allowed: boolean }[] = [
    { id: "attendance", href: `${base}/attendance`, icon: ClipboardCheckIcon, tone: TILE_TONES.meadow, allowed: permissions.has(SP.attendanceRead) || permissions.has(SP.attendanceManage) },
    { id: "announce", href: `${base}/announcements`, icon: MegaphoneIcon, tone: TILE_TONES.sunshine, allowed: permissions.has(SP.announcementsManage) },
    { id: "addStudent", href: `${base}/students`, icon: UserPlusIcon, tone: TILE_TONES.grape, allowed: permissions.has(SP.students) },
    { id: "import", href: `${base}/import`, icon: FileUpIcon, tone: TILE_TONES.sky, allowed: permissions.has(SP.importManage) },
  ];
  return all.filter((a) => a.allowed);
}

function checklistHref(id: string, base: string, permissions: ReadonlySet<string>): string | null {
  switch (id) {
    case "year":
    case "grades":
    case "subjects":
      return permissions.has(SP.academic) ? `${base}/academic` : null;
    case "teacher":
      return permissions.has(SP.staff) ? `${base}/teachers` : null;
    case "class":
      return permissions.has(SP.classManage) ? `${base}/classes` : null;
    case "students":
      return permissions.has(SP.students) ? `${base}/students` : null;
    default:
      return null;
  }
}

function MyClasses() {
  const t = useTranslations("school.dashboard");
  const { school } = useSchool();
  const classes = useQuery({
    queryKey: sk.classList(school.id, { mine: true, status: "ACTIVE", dashboard: true }),
    queryFn: () => fetchClasses(school.id, { mine: true, status: "ACTIVE" }, undefined, 24),
  });
  return (
    <section className="flex flex-col gap-3" aria-labelledby="my-classes-heading">
      <div className="flex items-center justify-between gap-3">
        <h2 id="my-classes-heading" className="font-heading text-heading">
          {t("myClasses")}
        </h2>
        <Link
          href={`/s/${encodeURIComponent(school.slug)}/classes`}
          className="inline-flex min-h-6 items-center text-sm font-semibold text-brand underline-offset-4 hover:underline"
        >
          {t("allClasses")}
        </Link>
      </div>
      {classes.isPending ? (
        <LoadingRows rows={2} />
      ) : classes.isError ? (
        <ErrorNotice message={errorMessage(classes.error, t("loadFailed"))} onRetry={() => void classes.refetch()} />
      ) : classes.data.items.length === 0 ? (
        <EmptyNotice>{t("noClasses")}</EmptyNotice>
      ) : (
        <div className="grid gap-4 sm:grid-cols-2 xl:grid-cols-3">
          {classes.data.items.map((c) => (
            <ClassCard key={c.id} cls={c} />
          ))}
        </div>
      )}
    </section>
  );
}
