"use client";

import { useQuery } from "@tanstack/react-query";
import { FileClockIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { useFormatInstant } from "@/components/calendar-preference";
import { EmptyNotice, ErrorNotice, LoadingRows, LoadMore } from "@/components/console/states";
import { Badge } from "@/components/ui/badge";
import { Link } from "@/i18n/navigation";
import { ApiRequestError } from "@/lib/api-error";
import { errorMessage } from "@/lib/console/errors";
import { attemptNote, examResultsHref, examReviewHref, splitExams } from "@/lib/exams/family/model";
import type { FamilyExamCard } from "@/lib/exams/family/queries";
import { familyKeys, fetchMyChildren, type MyChild } from "@/lib/family/queries";
import { childShortName } from "@/lib/family/names";
import { withActiveSchools } from "@/lib/family/schools";
import { cn } from "@/lib/utils";
import { useFamilyExamCards } from "./use-family-exams";
import { ChipCheck } from "@/components/ui/chip";

/**
 * A guardian's view of a child's online exams: what is coming up, open now and over, in each of the child's schools, with when
 * (in the class's own zone), whether the child sat it and, only when the API says so, a way to the published marks. Never a
 * question, a solution or an access code: the API sends none. With several children a chip picks one.
 */
export function FamilyExams({ initialStudentId }: { initialStudentId?: string }) {
  const t = useTranslations("family.exams.guardian");
  const children = useQuery({ queryKey: familyKeys.children, queryFn: fetchMyChildren });
  const [picked, setPicked] = useState<string | null>(initialStudentId ?? null);
  // A school that marked the child transferred offers nothing of its exams (M35).
  const kids = children.data?.children.filter((c) => c.permissions.canViewAcademics).map(withActiveSchools) ?? [];

  if (children.isPending) return <LoadingRows rows={3} />;
  if (children.isError) return <ErrorNotice message={errorMessage(children.error, t("loadFailed"))} onRetry={() => void children.refetch()} />;
  if (kids.length === 0) return <EmptyNotice>{t("noChildren")}</EmptyNotice>;
  const child = kids.find((k) => k.studentId === picked) ?? kids[0]!;

  return (
    <section aria-labelledby="family-exams-title" className="flex flex-col gap-4" data-testid="family-exams">
      <header className="flex flex-col gap-1">
        <h1 id="family-exams-title" className="text-title1">
          {t("title")}
        </h1>
        <p className="text-muted-foreground">{t("subtitle")}</p>
      </header>
      {kids.length > 1 ? <ChildChips kids={kids} selected={child.studentId} onPick={setPicked} label={t("filter")} /> : null}
      {child.schools.length === 0 ? (
        <EmptyNotice>{t("noSchools")}</EmptyNotice>
      ) : (
        child.schools.map((school) => (
          <div key={`${child.studentId}-${school.schoolId}`} className="flex flex-col gap-3">
            {child.schools.length > 1 ? <h2 className="text-heading">{school.schoolName}</h2> : null}
            <ExamList schoolId={school.schoolId} studentId={child.studentId} />
          </div>
        ))
      )}
    </section>
  );
}

function ChildChips({ kids, selected, onPick, label }: { kids: readonly MyChild[]; selected: string; onPick: (id: string) => void; label: string }) {
  return (
    <div role="group" aria-label={label} className="flex flex-wrap gap-2">
      {kids.map((child) => (
        <button
          key={child.studentId}
          type="button"
          aria-pressed={selected === child.studentId}
          onClick={() => onPick(child.studentId)}
          data-testid={`exams-child-${child.studentId}`}
          className={cn("inline-flex min-h-11 items-center justify-center gap-2 rounded-full border-2 px-4 text-sm font-medium", selected === child.studentId ? "border-primary bg-primary-soft text-brand" : "border-transparent bg-pressed hover:bg-primary-soft")}
        >
          <ChipCheck selected={selected === child.studentId} />
          {childShortName(child, kids)}
        </button>
      ))}
    </div>
  );
}

function ExamList({ schoolId, studentId }: { schoolId: string; studentId: string }) {
  const t = useTranslations("family.exams.guardian");
  const { query, cards } = useFamilyExamCards(schoolId, studentId);
  if (query.isPending) return <LoadingRows rows={2} />;
  // 403 (the school has exams off) and 404 (the link no longer allows it) are the same quiet answer: nothing to show
  if (query.isError && cards.length === 0) {
    const status = query.error instanceof ApiRequestError ? query.error.status : undefined;
    if (status === 403 || status === 404) return <EmptyNotice icon={FileClockIcon}>{t("off")}</EmptyNotice>;
    return <ErrorNotice message={errorMessage(query.error, t("loadFailed"))} onRetry={() => void query.refetch()} />;
  }
  if (cards.length === 0) return <EmptyNotice icon={FileClockIcon}>{t("empty")}</EmptyNotice>;
  const { upcoming, past } = splitExams(cards);
  return (
    <div className="flex flex-col gap-4" data-testid={`family-exams-${schoolId}`}>
      {upcoming.length > 0 ? (
        <Group title={t("upcoming")}>
          {upcoming.map((card) => (
            <ExamItem key={card.sittingId} card={card} studentId={studentId} schoolId={schoolId} />
          ))}
        </Group>
      ) : null}
      {past.length > 0 ? (
        <Group title={t("past")}>
          {past.map((card) => (
            <ExamItem key={card.sittingId} card={card} studentId={studentId} schoolId={schoolId} />
          ))}
        </Group>
      ) : null}
      <LoadMore hasMore={!!query.hasNextPage} loading={query.isFetchingNextPage} onClick={() => void query.fetchNextPage()} />
    </div>
  );
}

function Group({ title, children }: { title: string; children: React.ReactNode }) {
  return (
    <section className="flex flex-col gap-2">
      <h3 className="text-sm font-semibold tracking-wide text-muted-foreground uppercase">{title}</h3>
      <ul className="flex flex-col gap-3">{children}</ul>
    </section>
  );
}

function ExamItem({ card, studentId, schoolId }: { card: FamilyExamCard; studentId: string; schoolId: string }) {
  const t = useTranslations("family.exams");
  const g = useTranslations("family.exams.guardian");
  const formatInstant = useFormatInstant(card.timeZone);
  const note = attemptNote(card);
  const results = examResultsHref(card, studentId);
  const answers = examReviewHref(card, studentId, schoolId);
  return (
    <li className="flex flex-col gap-3 rounded-lg border bg-card p-4" data-testid="family-exam-card">
      <div className="flex flex-wrap items-start justify-between gap-2">
        <div className="min-w-0">
          <h4 className="text-lg font-bold break-words">{card.title}</h4>
          {card.subjectName ? <p className="text-sm text-muted-foreground">{card.subjectName}</p> : null}
        </div>
        <span className="flex flex-wrap gap-2">
          <Badge variant={card.state === "OPEN" ? "success" : "outline"}>{t(`state.${card.state}`)}</Badge>
          <Badge variant="secondary">{g(`attempt.${note}`)}</Badge>
        </span>
      </div>
      <ul className="flex flex-wrap gap-x-4 gap-y-1 text-sm">
        <li>{t("opens", { time: formatInstant(card.opensAt) })}</li>
        <li>{t("closes", { time: formatInstant(card.closesAt) })}</li>
        <li>{t("duration", { minutes: card.durationMinutes })}</li>
      </ul>
      {results || answers ? (
        <div className="flex flex-wrap gap-2">
          {answers ? (
            <Link href={answers} data-testid="family-exam-answers" className="inline-flex min-h-11 items-center rounded-full bg-secondary px-5 font-heading text-button font-bold text-secondary-foreground hover:bg-pressed">
              {g("answers")}
            </Link>
          ) : null}
          {results ? (
            <Link href={results} data-testid="family-exam-results" className="inline-flex min-h-11 items-center rounded-full bg-secondary px-5 font-heading text-button font-bold text-secondary-foreground hover:bg-pressed">
              {g("results")}
            </Link>
          ) : null}
        </div>
      ) : null}
    </li>
  );
}
