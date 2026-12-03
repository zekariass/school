"use client";

import { GraduationCapIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useFormatInstant } from "@/components/calendar-preference";
import { EmptyNotice, ErrorNotice, LoadingRows, LoadMore } from "@/components/console/states";
import { Badge } from "@/components/ui/badge";
import { errorMessage } from "@/lib/console/errors";
import { formatScore } from "@/lib/grading/entry";
import { bySubject, periodLinesOf, resultKind } from "@/lib/grading/family";
import type { FamilyPeriodGrade, FamilyPeriodResult, FamilyResult } from "@/lib/grading/types";
import { isFeatureOff } from "@/lib/grading/view";
import { useFamilyPeriodGrades, useFamilyPeriodResults, useFamilyResults } from "./use-grading";

/**
 * What a student or a guardian reads of one child in one school: the results of a period across subjects, the period grades the
 * school published and the results of published assessments, grouped by subject, newest first. Everything is shown exactly as
 * the API sent it: nothing is filtered, summed, averaged or ranked here (an average or a rank appears only when the API sent
 * one), and a draft or another child's mark is never part of the answer. `studentId` is the child for a guardian and absent for
 * a student reading their own.
 */
export function ResultsList({ schoolId, studentId, testId }: { schoolId: string; studentId: string | undefined; testId?: string }) {
  const t = useTranslations("family.grading");
  const { query, results } = useFamilyResults(schoolId, studentId);
  const periods = useFamilyPeriodGrades(schoolId, studentId);
  const summaries = useFamilyPeriodResults(schoolId, studentId);

  if (query.isPending) return <LoadingRows rows={3} />;
  if (query.isError)
    return isFeatureOff(query.error) ? (
      <EmptyNotice icon={GraduationCapIcon}>{t("off")}</EmptyNotice>
    ) : (
      <ErrorNotice message={errorMessage(query.error, t("loadFailed"))} onRetry={() => void query.refetch()} />
    );
  const lines = periods.data ?? [];
  const overall = summaries.data ?? [];
  const nothing = results.length === 0 && lines.length === 0 && overall.length === 0;
  // "Nothing published" is said only once the period results are answered too.
  if (nothing && summaries.isPending) return <LoadingRows rows={3} />;
  if (nothing && !summaries.isError) return <EmptyNotice icon={GraduationCapIcon}>{t("empty")}</EmptyNotice>;

  const groups = bySubject(results);
  // Subjects that have a published period line but no result still get their line.
  const onlyPeriods = bySubject(lines.filter((l) => !groups.some((g) => g.key === l.subjectId)));
  return (
    <div className="flex flex-col gap-6" data-testid={testId ?? "results-list"}>
      {summaries.isError ? <ErrorNotice message={errorMessage(summaries.error, t("loadFailed"))} onRetry={() => void summaries.refetch()} /> : null}
      {overall.length > 0 ? (
        <ul className="grid gap-3 md:grid-cols-2">
          {overall.map((r) => (
            <PeriodResultCard key={`${r.classId}-${r.academicPeriodId}`} result={r} />
          ))}
        </ul>
      ) : null}
      {[...groups.map((g) => ({ key: g.key, name: g.name, results: g.items })), ...onlyPeriods.map((g) => ({ key: g.key, name: g.name, results: [] as FamilyResult[] }))].map((group) => (
        <section key={group.key || "none"} aria-labelledby={`subject-${group.key || "none"}`} className="flex flex-col gap-3" data-testid="results-subject">
          <h2 id={`subject-${group.key || "none"}`} className="text-lg font-bold">
            {group.name ?? t("noSubject")}
          </h2>
          {periodLinesOf(lines, group.key).map((line) => (
            <PeriodLine key={`${line.classId}-${line.academicPeriodId}`} line={line} />
          ))}
          <ul className="grid gap-3 md:grid-cols-2">
            {group.results.map((result) => (
              <ResultCard key={result.assessmentId} result={result} />
            ))}
          </ul>
        </section>
      ))}
      <LoadMore hasMore={!!query.hasNextPage} loading={query.isFetchingNextPage} onClick={() => void query.fetchNextPage()} />
    </div>
  );
}

/** The child's own result across subjects for a period. A rank and the size of the ranked group only when the API sent them. */
function PeriodResultCard({ result }: { result: FamilyPeriodResult }) {
  const t = useTranslations("family.grading.overall");
  const format = useFormatInstant();
  const sent = (v: number | undefined): v is number => v !== undefined && v !== null;
  return (
    <li className="flex flex-col gap-1 rounded-2xl border bg-accent/40 p-4" data-testid="overall-result">
      <div className="flex flex-wrap items-center gap-2">
        <Badge>{t("badge")}</Badge>
        {result.periodName ? <span className="font-semibold">{result.periodName}</span> : null}
        {result.className ? <span className="text-sm text-muted-foreground">{result.className}</span> : null}
      </div>
      {sent(result.averageScore) ? (
        <p className="text-xl font-extrabold tabular-nums">
          {t("average", { score: formatScore(result.averageScore) })}
          {result.gradeLabel ? (
            <Badge variant="secondary" className="ms-2 align-middle">
              {result.gradeLabel}
            </Badge>
          ) : null}
        </p>
      ) : null}
      {sent(result.totalScore) ? <p className="text-sm tabular-nums">{t("total", { score: formatScore(result.totalScore) })}</p> : null}
      {sent(result.subjectsCounted) ? <p className="text-sm">{t("subjects", { subjects: result.subjectsCounted })}</p> : null}
      {sent(result.classRank) ? (
        <p className="text-sm font-semibold" data-testid="overall-rank">
          {sent(result.classSize) ? t("classRankOf", { rank: result.classRank, size: result.classSize }) : t("classRank", { rank: result.classRank })}
        </p>
      ) : null}
      {sent(result.gradeRank) ? (
        <p className="text-sm font-semibold">
          {sent(result.gradeSize) ? t("gradeRankOf", { rank: result.gradeRank, size: result.gradeSize }) : t("gradeRank", { rank: result.gradeRank })}
        </p>
      ) : null}
      {result.conductLabel ? <p className="text-sm">{t("conduct", { conduct: result.conductLabel })}</p> : null}
      {result.promotionDecision !== "NONE" ? <p className="text-sm font-semibold">{t(`promotion.${result.promotionDecision}`)}</p> : null}
      {result.homeroomComment ? <p className="text-sm whitespace-pre-wrap">{result.homeroomComment}</p> : null}
      <p className="text-xs text-muted-foreground">{t("published", { when: format(result.publishedAt) })}</p>
    </li>
  );
}

function PeriodLine({ line }: { line: FamilyPeriodGrade }) {
  const t = useTranslations("family.grading");
  return (
    <div className="flex flex-col gap-1 rounded-2xl border bg-accent/40 p-4" data-testid="period-result">
      <div className="flex flex-wrap items-center gap-2">
        <Badge>{t("period.badge")}</Badge>
        <span className="font-semibold">{line.periodName ?? t("period.unnamed")}</span>
        {line.className ? <span className="text-sm text-muted-foreground">{line.className}</span> : null}
      </div>
      <p className="text-xl font-extrabold tabular-nums">
        {line.score === undefined || line.score === null ? t("result.noMark") : t("period.score", { score: formatScore(line.score) })}
        {line.gradeLabel ? <Badge variant="secondary" className="ms-2 align-middle">{line.gradeLabel}</Badge> : null}
      </p>
      {line.teacherComment ? <p className="text-sm whitespace-pre-wrap">{line.teacherComment}</p> : null}
    </div>
  );
}

function ResultCard({ result }: { result: FamilyResult }) {
  const t = useTranslations("family.grading");
  const tt = useTranslations("school.grading.types");
  const format = useFormatInstant();
  const kind = resultKind(result);
  return (
    <li className="flex flex-col gap-2 rounded-2xl border bg-card p-4" data-testid="result-card">
      <div className="flex flex-wrap items-center gap-2">
        <Badge variant="outline">{tt(result.assessmentType)}</Badge>
        {result.className ? <span className="text-sm text-muted-foreground">{result.className}</span> : null}
      </div>
      <h3 className="text-base font-bold">{result.title}</h3>
      <p className="text-xl font-extrabold tabular-nums" data-testid="result-mark">
        {kind === "absent"
          ? t("result.absent")
          : kind === "excused"
            ? t("result.excused")
            : kind === "none"
              ? t("result.noMark")
              : result.maxScore !== undefined && result.maxScore !== null
                ? t("result.score", { score: formatScore(result.score!), max: formatScore(result.maxScore) })
                : formatScore(result.score!)}
        {result.gradeLabel ? <Badge variant="secondary" className="ms-2 align-middle">{result.gradeLabel}</Badge> : null}
      </p>
      {result.rubricScores.length > 0 ? (
        <ul className="flex flex-col gap-1 text-sm" aria-label={t("result.rubric")}>
          {result.rubricScores.map((s, i) => (
            <li key={i}>
              <span className="font-medium">{s.criterionTitle}</span>
              {s.levelLabel ? <span className="ms-2">{s.levelLabel}</span> : null}
              <span className="ms-2 text-muted-foreground tabular-nums">{t("result.points", { points: formatScore(s.points) })}</span>
              {s.comment ? <span className="block text-muted-foreground whitespace-pre-wrap">{s.comment}</span> : null}
            </li>
          ))}
        </ul>
      ) : null}
      {result.feedback ? (
        <div className="rounded-xl bg-muted/60 p-3 text-sm">
          <p className="font-medium">{t("result.feedback")}</p>
          <p className="whitespace-pre-wrap">{result.feedback}</p>
        </div>
      ) : null}
      <p className="text-xs text-muted-foreground">{t("result.published", { when: format(result.publishedAt) })}</p>
    </li>
  );
}
