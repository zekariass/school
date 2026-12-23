"use client";

import { CircleOffIcon, GaugeIcon, ListChecksIcon, SearchXIcon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useState } from "react";
import { useFormatInstant } from "@/components/calendar-preference";
import { EmptyNotice, ErrorNotice, LoadMore, LoadingRows } from "@/components/console/states";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs";
import { ApiRequestError } from "@/lib/api-error";
import { errorMessage } from "@/lib/console/errors";
import { hasBasisNote, levelCounts, scorePercent } from "@/lib/curriculum/mastery";
import { pickText } from "@/lib/curriculum/text";
import { EVIDENCE_SOURCES, MASTERY_LEVELS, type Evidence, type Mastery } from "@/lib/curriculum/types";
import { LevelMeter } from "./level-meter";
import { RecordMasteryDialog } from "./record-mastery-dialog";
import { ObjectiveText } from "./topic-tree";
import { useEvidence, useMastery } from "./use-curriculum";
import { Notice } from "@/components/ui/notice";

/** What an unreadable answer means here: 404 is "nothing to show" (the API answers it for everybody who may not read, a missing student included), 403 is the feature being off. */
function useProgressProblem() {
  const t = useTranslations("school.curriculum.progress");
  return (error: unknown) => {
    if (error instanceof ApiRequestError && error.status === 404) return { kind: "nothing" as const, text: t("nothing") };
    if (error instanceof ApiRequestError && error.problem?.code === "curriculum.feature_disabled") return { kind: "off" as const, text: t("off") };
    return { kind: "error" as const, text: errorMessage(error, t("loadFailed")) };
  };
}

/**
 * One student's mastery and evidence, as the API answers them for this reader: the student, their teachers and their
 * guardians (the API answers 404 to everybody else, which this screen shows as "nothing to show", never as "not allowed").
 * The teacher's note appears only when the API sent it (staff). Evidence is not mastery: it is listed apart and is
 * read only when its tab is opened (every read of somebody else's progress is audited). Nothing here is stored, put in an
 * address, a title, a toast or a log; the cache forgets it three minutes after the screen is left.
 */
export function StudentProgress({
  schoolId,
  studentId,
  studentName,
  canRecord = false,
  headingLevel = 2,
}: {
  schoolId: string;
  studentId: string;
  /** For the record dialog's title only. */
  studentName?: string;
  /** Offered to teachers who may record; the API still decides (one sentence for every refusal). */
  canRecord?: boolean;
  headingLevel?: 2 | 3;
}) {
  const t = useTranslations("school.curriculum.progress");
  const [recording, setRecording] = useState(false);
  const [evidenceOpen, setEvidenceOpen] = useState(false);
  const Heading = headingLevel === 2 ? "h2" : "h3";

  return (
    <section aria-labelledby={`progress-${studentId}`} className="flex flex-col gap-4" data-testid="student-progress">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <Heading id={`progress-${studentId}`} className="text-title2">
          {t("title")}
        </Heading>
        {canRecord ? (
          <Button type="button" onClick={() => setRecording(true)} data-testid="record-mastery-open">
            <GaugeIcon aria-hidden />
            {t("record")}
          </Button>
        ) : null}
      </div>
      <p className="text-sm text-muted-foreground">{t("help")}</p>
      <Tabs
        defaultValue="mastery"
        onValueChange={(value) => {
          if (value === "evidence") setEvidenceOpen(true);
        }}
        className="gap-3"
      >
        <TabsList aria-label={t("tabsLabel")} className="h-auto w-fit">
          <TabsTrigger value="mastery" className="min-h-11 px-4">
            <GaugeIcon aria-hidden />
            {t("tabs.mastery")}
          </TabsTrigger>
          <TabsTrigger value="evidence" className="min-h-11 px-4" data-testid="progress-tab-evidence">
            <ListChecksIcon aria-hidden />
            {t("tabs.evidence")}
          </TabsTrigger>
        </TabsList>
        <TabsContent value="mastery">
          <MasteryList schoolId={schoolId} studentId={studentId} />
        </TabsContent>
        <TabsContent value="evidence">
          <EvidenceList schoolId={schoolId} studentId={studentId} enabled={evidenceOpen} />
        </TabsContent>
      </Tabs>
      {recording ? <RecordMasteryDialog schoolId={schoolId} studentId={studentId} studentName={studentName ?? t("thisStudent")} onClose={() => setRecording(false)} /> : null}
    </section>
  );
}

function MasteryList({ schoolId, studentId }: { schoolId: string; studentId: string }) {
  const t = useTranslations("school.curriculum.progress");
  const problem = useProgressProblem();
  const mastery = useMastery(schoolId, studentId);
  if (mastery.query.isPending) return <LoadingRows rows={3} />;
  if (mastery.query.isError) return <Problem error={mastery.query.error} classify={problem} onRetry={() => void mastery.query.refetch()} />;
  if (mastery.items.length === 0) return <EmptyNotice icon={GaugeIcon}>{t("masteryEmpty")}</EmptyNotice>;
  const counts = levelCounts(mastery.items);
  return (
    <div className="flex flex-col gap-3">
      <MasterySummary counts={counts} />
      <ul className="flex flex-col gap-2" data-testid="mastery-list">
        {mastery.items.map((item) => (
          <MasteryRow key={item.id} item={item} />
        ))}
      </ul>
      <LoadMore hasMore={!!mastery.query.hasNextPage} loading={mastery.query.isFetchingNextPage} onClick={() => void mastery.query.fetchNextPage()} />
    </div>
  );
}

/** The count of the listed decisions at each level (what is on screen, not a claim about the whole record). */
function MasterySummary({ counts }: { counts: ReturnType<typeof levelCounts> }) {
  const t = useTranslations("school.curriculum.level");
  const tp = useTranslations("school.curriculum.progress");
  return (
    <ul aria-label={tp("summary")} className="flex flex-wrap gap-2" data-testid="mastery-summary">
      {MASTERY_LEVELS.map((level) => (
        <li key={level}>
          <Badge variant="outline" className="min-h-7 gap-1.5 px-3 text-sm">
            <span>{t(level)}</span>
            <span className="font-extrabold tabular-nums">{counts[level]}</span>
          </Badge>
        </li>
      ))}
    </ul>
  );
}

function MasteryRow({ item }: { item: Mastery }) {
  const t = useTranslations("school.curriculum.progress");
  const locale = useLocale();
  const formatInstant = useFormatInstant();
  return (
    <li className="flex flex-col gap-2 rounded-lg border bg-card p-3" data-testid="mastery-row">
      <div className="flex flex-wrap items-start justify-between gap-2">
        <span className="flex min-w-0 flex-1 flex-col gap-0.5">
          <ObjectiveText objective={item.objective} />
          <span className="text-xs text-muted-foreground">{pickText(item.objective.topicTitle, locale)}</span>
        </span>
        <LevelMeter level={item.level} />
      </div>
      <p className="text-xs text-muted-foreground">{t("decidedOn", { when: formatInstant(item.decidedAt) })}</p>
      {hasBasisNote(item) ? (
        <Notice tone="neutral" data-testid="mastery-note">
          <span className="me-1 font-semibold">{t("teacherNote")}</span>
          {item.basisNote}
        </Notice>
      ) : null}
    </li>
  );
}

function EvidenceList({ schoolId, studentId, enabled }: { schoolId: string; studentId: string; enabled: boolean }) {
  const t = useTranslations("school.curriculum.progress");
  const problem = useProgressProblem();
  const evidence = useEvidence(schoolId, studentId, enabled);
  if (!enabled || evidence.query.isPending) return <LoadingRows rows={3} />;
  if (evidence.query.isError) return <Problem error={evidence.query.error} classify={problem} onRetry={() => void evidence.query.refetch()} />;
  if (evidence.items.length === 0) return <EmptyNotice icon={ListChecksIcon}>{t("evidenceEmpty")}</EmptyNotice>;
  return (
    <div className="flex flex-col gap-3">
      <p className="text-sm text-muted-foreground">{t("evidenceHelp")}</p>
      <ul className="flex flex-col gap-2" data-testid="evidence-list">
        {evidence.items.map((item) => (
          <EvidenceRow key={item.id} item={item} />
        ))}
      </ul>
      <LoadMore hasMore={!!evidence.query.hasNextPage} loading={evidence.query.isFetchingNextPage} onClick={() => void evidence.query.fetchNextPage()} />
    </div>
  );
}

function EvidenceRow({ item }: { item: Evidence }) {
  const t = useTranslations("school.curriculum.progress");
  const tSource = useTranslations("school.curriculum.evidenceSource");
  const locale = useLocale();
  const formatInstant = useFormatInstant();
  const percent = scorePercent(item.scoreNormalized);
  const known = (EVIDENCE_SOURCES as readonly string[]).includes(item.source);
  return (
    <li className="flex flex-col gap-1 rounded-lg border bg-card p-3" data-testid="evidence-row">
      <div className="flex flex-wrap items-start justify-between gap-2">
        <span className="flex min-w-0 flex-1 flex-col gap-0.5">
          <ObjectiveText objective={item.objective} />
          <span className="text-xs text-muted-foreground">{pickText(item.objective.topicTitle, locale)}</span>
        </span>
        <Badge variant="secondary">{known ? tSource(item.source) : item.source}</Badge>
      </div>
      <p className="flex flex-wrap gap-x-4 text-xs text-muted-foreground">
        <span>{formatInstant(item.observedAt)}</span>
        {percent !== null ? <span>{t("score", { percent })}</span> : null}
      </p>
    </li>
  );
}

function Problem({ error, classify, onRetry }: { error: unknown; classify: (error: unknown) => { kind: "nothing" | "off" | "error"; text: string }; onRetry: () => void }) {
  const result = classify(error);
  if (result.kind === "nothing") return <EmptyNotice icon={SearchXIcon}>{result.text}</EmptyNotice>;
  if (result.kind === "off") return <EmptyNotice icon={CircleOffIcon}>{result.text}</EmptyNotice>;
  return <ErrorNotice message={result.text} onRetry={onRetry} />;
}
