"use client";

import { useTranslations } from "next-intl";
import { useFormatInstant } from "@/components/calendar-preference";
import { Badge } from "@/components/ui/badge";
import { formatScore } from "@/lib/grading/entry";
import { resultKind } from "@/lib/grading/family";
import type { FamilyPeriodGrade, FamilyPeriodResult, FamilyResult } from "@/lib/grading/types";

/** The child's own result across subjects for a period. A rank and the size of the ranked group only when the API sent them. */
export function PeriodResultCard({ result }: { result: FamilyPeriodResult }) {
  const t = useTranslations("family.grading.overall");
  const format = useFormatInstant();
  const sent = (v: number | undefined): v is number => v !== undefined && v !== null;
  return (
    <li className="flex flex-col gap-1 rounded-lg border bg-accent/40 p-4" data-testid="overall-result">
      <div className="flex flex-wrap items-center gap-2">
        <Badge>{t("badge")}</Badge>
        {result.periodName ? <span className="font-semibold">{result.periodName}</span> : null}
        {result.className ? <span className="text-sm text-muted-foreground">{result.className}</span> : null}
      </div>
      {sent(result.averageScore) ? (
        <p className="font-heading text-title2 tabular-nums">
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

export function PeriodLine({ line }: { line: FamilyPeriodGrade }) {
  const t = useTranslations("family.grading");
  return (
    <div className="flex flex-col gap-1 rounded-lg border bg-accent/40 p-4" data-testid="period-result">
      <div className="flex flex-wrap items-center gap-2">
        <Badge>{t("period.badge")}</Badge>
        <span className="font-semibold">{line.periodName ?? t("period.unnamed")}</span>
        {line.className ? <span className="text-sm text-muted-foreground">{line.className}</span> : null}
      </div>
      <p className="font-heading text-title2 tabular-nums">
        {line.score === undefined || line.score === null ? t("result.noMark") : t("period.score", { score: formatScore(line.score) })}
        {line.gradeLabel ? <Badge variant="secondary" className="ms-2 align-middle">{line.gradeLabel}</Badge> : null}
      </p>
      {line.teacherComment ? <p className="text-sm whitespace-pre-wrap">{line.teacherComment}</p> : null}
    </div>
  );
}

export function ResultCard({ result, showSubject = false }: { result: FamilyResult; showSubject?: boolean }) {
  const t = useTranslations("family.grading");
  const tt = useTranslations("school.grading.types");
  const format = useFormatInstant();
  const kind = resultKind(result);
  return (
    <li className="flex flex-col gap-2 rounded-lg border bg-card p-4" data-testid="result-card">
      <div className="flex flex-wrap items-center gap-2">
        <Badge variant="outline">{tt(result.assessmentType)}</Badge>
        {showSubject && result.subjectName ? <span className="text-sm font-medium">{result.subjectName}</span> : null}
        {result.className ? <span className="text-sm text-muted-foreground">{result.className}</span> : null}
      </div>
      <h3 className="text-base font-bold">{result.title}</h3>
      <p className="font-heading text-title2 tabular-nums" data-testid="result-mark">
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
        <div className="rounded-lg bg-muted/60 p-3 text-sm">
          <p className="font-medium">{t("result.feedback")}</p>
          <p className="whitespace-pre-wrap">{result.feedback}</p>
        </div>
      ) : null}
      <p className="text-xs text-muted-foreground">{t("result.published", { when: format(result.publishedAt) })}</p>
    </li>
  );
}
