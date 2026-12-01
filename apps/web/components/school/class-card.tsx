"use client";

import { useQuery } from "@tanstack/react-query";
import { SmileIcon, UsersIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { Badge } from "@/components/ui/badge";
import { Link } from "@/i18n/navigation";
import { readableOn } from "@/lib/points/categories";
import { toClassCard } from "@/lib/school/class-view";
import { fetchClassTeachers, sk, type ClassView } from "@/lib/school/queries";
import { cn } from "@/lib/utils";
import { useSchool } from "./school-context";

/** A friendly class card: icon on the class color, name, grade, who teaches it and how many students. */
export function ClassCard({ cls, headingLevel = 3 }: { cls: ClassView; headingLevel?: 2 | 3 }) {
  const t = useTranslations("school.classes");
  const tRole = useTranslations("school.teacherRole");
  const { school } = useSchool();
  const card = toClassCard(cls);
  const Heading = headingLevel === 2 ? "h2" : "h3";

  return (
    <Link
      href={`/s/${encodeURIComponent(school.slug)}/classes/${cls.id}`}
      className={cn(
        "group flex min-h-44 flex-col overflow-hidden rounded-3xl border bg-card shadow-sm transition-all hover:-translate-y-0.5 hover:shadow-md focus-visible:ring-[3px] focus-visible:ring-ring/50 focus-visible:outline-none",
        card.archived && "opacity-70",
      )}
    >
      <div
        data-testid="class-card-band"
        style={{ backgroundColor: card.color, color: readableOn(card.color) }}
        className="relative isolate flex items-center gap-3 overflow-hidden px-4 py-4"
      >
        <span aria-hidden className="pointer-events-none absolute -end-6 -top-10 -z-10 size-28 rounded-full bg-current opacity-10" />
        <span aria-hidden className="grid size-14 shrink-0 place-items-center rounded-2xl bg-white/35 text-3xl shadow-inner transition-transform group-hover:scale-105">
          {card.icon}
        </span>
        <div className="min-w-0 flex-1">
          <Heading className="truncate text-xl font-extrabold">{card.name}</Heading>
          <p className="truncate text-sm font-semibold opacity-80">{[card.grade, card.year].filter(Boolean).join(" · ") || t("noGrade")}</p>
        </div>
      </div>
      <div className="flex flex-1 flex-col gap-3 p-4">
        <TeacherNames classId={cls.id} count={card.teacherCount} />
        <div className="mt-auto flex flex-wrap items-center gap-2 text-sm text-muted-foreground">
          <span className="inline-flex items-center gap-1.5 font-semibold text-foreground">
            <SmileIcon className="size-4" aria-hidden />
            {t("studentCount", { count: card.studentCount })}
          </span>
          <span className="inline-flex items-center gap-1.5">
            <UsersIcon className="size-4" aria-hidden />
            {t("teacherCount", { count: card.teacherCount })}
          </span>
          {card.myTeacherRole ? <Badge variant="secondary">{tRole(card.myTeacherRole)}</Badge> : null}
          {card.archived ? <Badge variant="outline">{t("archivedBadge")}</Badge> : null}
        </div>
      </div>
    </Link>
  );
}

/** The lead teacher's name (and "+N"), loaded per card and cached. */
function TeacherNames({ classId, count }: { classId: string; count: number }) {
  const t = useTranslations("school.classes");
  const { school } = useSchool();
  const teachers = useQuery({
    queryKey: sk.classTeachers(school.id, classId),
    queryFn: () => fetchClassTeachers(school.id, classId),
    staleTime: 300_000,
    enabled: count > 0,
  });
  if (count === 0) return <p className="text-sm text-muted-foreground">{t("noTeachers")}</p>;
  if (!teachers.data) return <p className="h-5 text-sm text-muted-foreground" aria-hidden />;
  const [lead, ...rest] = teachers.data;
  if (!lead) return <p className="text-sm text-muted-foreground">{t("noTeachers")}</p>;
  return (
    <p className="truncate text-sm">
      <span className="font-semibold">{lead.displayName}</span>
      {rest.length > 0 ? <span className="text-muted-foreground"> {t("moreTeachers", { count: rest.length })}</span> : null}
    </p>
  );
}
