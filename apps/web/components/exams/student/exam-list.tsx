"use client";

import { FileClockIcon, RefreshCwIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useEffect, useState } from "react";
import { useFormatInstant } from "@/components/calendar-preference";
import { EmptyNotice, ErrorNotice, LoadingRows, LoadMore } from "@/components/console/states";
import { SelectField } from "@/components/school/fields";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Link } from "@/i18n/navigation";
import { errorMessage } from "@/lib/console/errors";
import { examDeviceKeys } from "@/lib/exams/student/device-keys";
import { isExamsOff } from "@/lib/exams/student/errors";
import { examActions } from "@/lib/exams/student/model";
import { examPath } from "@/lib/exams/student/paths";
import type { ExamCard } from "@/lib/exams/student/types";
import { AfterExam } from "./after-exam";
import { useExamCards } from "./use-exams";

/** "My exams": the cards the API sends for each of the student's schools. */
export function StudentExams({ userId, schools }: { userId: string; schools: readonly { schoolId: string; schoolName: string }[] }) {
  const t = useTranslations("family.exams");
  const [schoolId, setSchoolId] = useState(schools[0]?.schoolId ?? "");
  const school = schools.find((s) => s.schoolId === schoolId) ?? schools[0];
  if (!school) return <EmptyNotice>{t("empty")}</EmptyNotice>;
  return (
    <div className="flex flex-col gap-6" data-testid="student-exams">
      <header className="flex flex-col gap-1">
        <h1 className="text-3xl font-bold">{t("title")}</h1>
        <p className="text-muted-foreground">{t("subtitle")}</p>
      </header>
      {schools.length > 1 ? (
        <SelectField label={t("school")} value={school.schoolId} onChange={setSchoolId} options={schools.map((s) => ({ value: s.schoolId, label: s.schoolName }))} className="max-w-sm" />
      ) : (
        <p className="text-sm font-medium text-muted-foreground">{school.schoolName}</p>
      )}
      <ExamCardList key={school.schoolId} userId={userId} schoolId={school.schoolId} />
    </div>
  );
}

export function ExamCardList({ userId, schoolId }: { userId: string; schoolId: string }) {
  const t = useTranslations("family.exams");
  const { query, cards } = useExamCards(schoolId);

  // An exam that is over needs its device key no longer.
  useEffect(() => {
    for (const card of cards) if (card.attempt === "SUBMITTED" || card.state === "CLOSED") examDeviceKeys().discard(userId, card.sittingId);
  }, [cards, userId]);

  if (query.isPending) return <LoadingRows rows={3} />;
  if (query.isError && isExamsOff(query.error)) return <EmptyNotice icon={FileClockIcon}>{t("off")}</EmptyNotice>;
  if (query.isError && cards.length === 0) return <ErrorNotice message={errorMessage(query.error, t("loadFailed"))} onRetry={() => void query.refetch()} />;

  return (
    <div className="flex flex-col gap-3">
      <div className="flex justify-end">
        <Button type="button" variant="outline" onClick={() => void query.refetch()} disabled={query.isFetching}>
          <RefreshCwIcon aria-hidden />
          {t("refresh")}
        </Button>
      </div>
      {cards.length === 0 ? (
        <EmptyNotice icon={FileClockIcon}>{t("empty")}</EmptyNotice>
      ) : (
        <ul className="flex flex-col gap-3">
          {cards.map((card) => (
            <Card key={card.sittingId} schoolId={schoolId} card={card} />
          ))}
        </ul>
      )}
      <LoadMore hasMore={!!query.hasNextPage} loading={query.isFetchingNextPage} onClick={() => void query.fetchNextPage()} />
    </div>
  );
}

function Card({ schoolId, card }: { schoolId: string; card: ExamCard }) {
  const t = useTranslations("family.exams");
  const formatInstant = useFormatInstant(card.timeZone);
  const actions = examActions(card);
  return (
    <li className="flex flex-col gap-3 rounded-2xl border bg-card p-4 shadow-sm" data-testid="exam-card">
      <div className="flex flex-wrap items-start justify-between gap-2">
        <div className="min-w-0">
          <h2 className="text-lg font-bold break-words">{card.title}</h2>
          {card.subjectName ? <p className="text-sm text-muted-foreground">{card.subjectName}</p> : null}
        </div>
        <span className="flex flex-wrap gap-2">
          <Badge variant={card.state === "OPEN" ? "default" : "outline"}>{t(`state.${card.state}`)}</Badge>
          {card.attempt === "NOT_STARTED" ? null : <Badge variant="secondary">{t(`attempt.${card.attempt}`)}</Badge>}
        </span>
      </div>
      <ul className="flex flex-wrap gap-x-4 gap-y-1 text-sm">
        <li>{t("opens", { time: formatInstant(card.opensAt) })}</li>
        <li>{t("closes", { time: formatInstant(card.closesAt) })}</li>
        <li>{t("duration", { minutes: card.durationMinutes })}</li>
        {card.accessCodeRequired ? <li>{t("codeNeeded")}</li> : null}
      </ul>
      <div className="flex flex-wrap gap-2">
        <Link
          href={examPath(schoolId, card.sittingId)}
          data-testid={actions.open ? "exam-open" : "exam-details"}
          className={
            actions.open
              ? "inline-flex min-h-11 items-center rounded-full border border-primary bg-primary px-4 text-sm font-semibold text-primary-foreground hover:bg-primary/90"
              : "inline-flex min-h-11 items-center rounded-full border px-4 text-sm font-semibold hover:bg-accent"
          }
        >
          {t(actions.resume ? "continue" : actions.open ? "start" : "details")}
        </Link>
      </div>
      {actions.over ? <AfterExam schoolId={schoolId} quizId={card.quizId} /> : null}
    </li>
  );
}
