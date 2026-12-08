"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { FileBadgeIcon, Loader2Icon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { EmptyNotice, ErrorNotice, LoadingRows } from "@/components/console/states";
import { ConfirmDialog } from "@/components/school/confirm-dialog";
import { CheckboxField, SelectField } from "@/components/school/fields";
import { useSchool } from "@/components/school/school-context";
import { Button } from "@/components/ui/button";
import { Card, CardContent } from "@/components/ui/card";
import { errorMessage } from "@/lib/console/errors";
import { DOCUMENTS_GC_MS, issueReportCards, rk, type ClassIssueRequest, type ClassIssueResult, type DocumentCapabilities } from "@/lib/reportcards/queries";
import { outcomeCounts } from "@/lib/reportcards/view";
import { fetchClasses, fetchPeriods, fetchRoster, sk } from "@/lib/school/queries";
import { PrintChoices } from "./parts";
import { useKeyTracker, useTemplates } from "./use-reportcards";

const base = { staleTime: 5 * 60_000, gcTime: DOCUMENTS_GC_MS, retry: false } as const;

/**
 * Issues the report cards of a class and period from the published results. The API answers per student; names come from the
 * class's roster. Nothing about a mark is read or shown here.
 */
export function IssueView({ caps }: { caps: DocumentCapabilities }) {
  const t = useTranslations("school.reportcards");
  const { school } = useSchool();
  const queryClient = useQueryClient();
  const keys = useKeyTracker();
  const [classId, setClassId] = useState("");
  const [periodId, setPeriodId] = useState("");
  const [templateId, setTemplateId] = useState("");
  const [language, setLanguage] = useState("");
  const [replace, setReplace] = useState(false);
  const [some, setSome] = useState(false);
  const [studentIds, setStudentIds] = useState<readonly string[]>([]);
  const [confirming, setConfirming] = useState(false);

  const classes = useQuery({ queryKey: sk.classList(school.id, { documents: true }), queryFn: () => fetchClasses(school.id, {}, undefined, 100), ...base });
  const cls = classes.data?.items.find((c) => c.id === classId);
  const periods = useQuery({ queryKey: sk.periods(school.id, cls?.academicYearId ?? "none"), queryFn: () => fetchPeriods(school.id, cls!.academicYearId), enabled: !!cls, ...base });
  const roster = useQuery({ queryKey: sk.classRoster(school.id, classId), queryFn: () => fetchRoster(school.id, classId), enabled: !!classId, ...base });
  const templates = useTemplates(school.id);

  const issue = useMutation({
    gcTime: 0,
    mutationFn: ({ classId: target, body }: { classId: string; body: ClassIssueRequest }) => issueReportCards(school.id, target, body, keys.keyFor({ target, body })),
    onSuccess: () => {
      keys.done();
      setConfirming(false);
      return queryClient.invalidateQueries({ queryKey: rk.school(school.id) });
    },
    onError: () => setConfirming(false),
  });

  const ready = caps.readyToIssue === true && !!cls && !!periodId && (!some || studentIds.length > 0);
  const send = () =>
    issue.mutate({
      classId,
      body: {
        academicPeriodId: periodId,
        studentIds: some ? [...studentIds] : undefined,
        templateId: templateId || undefined,
        language: language || undefined,
        replace,
      },
    });
  const reset = () => {
    setStudentIds([]);
    issue.reset();
  };

  if (classes.isPending) return <LoadingRows rows={3} />;
  if (classes.isError) return <ErrorNotice message={errorMessage(classes.error, t("loadFailed"))} onRetry={() => void classes.refetch()} />;
  if (classes.data.items.length === 0) return <EmptyNotice icon={FileBadgeIcon}>{t("issue.noClasses")}</EmptyNotice>;

  return (
    <div className="flex max-w-4xl flex-col gap-4" data-testid="issue-view">
      <Card>
        <CardContent className="flex flex-col gap-4 px-4 py-4">
          <p className="text-sm text-muted-foreground">{caps.secondSignatureRequired ? t("issue.helpSecond") : t("issue.help")}</p>
          <div className="grid gap-3 sm:grid-cols-2">
            <SelectField
              label={t("filters.class")}
              value={classId}
              onChange={(v) => {
                setClassId(v);
                setPeriodId("");
                reset();
              }}
              options={classes.data.items.map((c) => ({ value: c.id, label: `${c.name} · ${c.academicYearName}` }))}
            />
            <SelectField
              label={t("filters.period")}
              value={periodId}
              onChange={(v) => {
                setPeriodId(v);
                issue.reset();
              }}
              options={(periods.data ?? []).map((p) => ({ value: p.id, label: p.name }))}
              disabled={!cls}
            />
          </div>
          <PrintChoices
            type="REPORT_CARD"
            templates={templates.data ?? []}
            languages={caps.languages}
            templateId={templateId}
            language={language}
            onTemplate={setTemplateId}
            onLanguage={setLanguage}
          />
          <CheckboxField label={t("issue.replace")} hint={t("issue.replaceHelp")} checked={replace} onChange={setReplace} />
          <CheckboxField label={t("issue.some")} checked={some} onChange={setSome} disabled={!cls} />
          {some && cls ? (
            <fieldset className="flex max-h-72 flex-col overflow-y-auto rounded-xl border p-3">
              <legend className="sr-only">{t("issue.students")}</legend>
              {roster.isPending ? <LoadingRows rows={3} /> : null}
              {(roster.data ?? []).map((s) => (
                <CheckboxField
                  key={s.studentId}
                  label={s.displayName}
                  checked={studentIds.includes(s.studentId)}
                  onChange={(checked) => setStudentIds((list) => (checked ? [...list, s.studentId] : list.filter((id) => id !== s.studentId)))}
                />
              ))}
            </fieldset>
          ) : null}
          <div className="flex flex-wrap items-center gap-3">
            <Button type="button" disabled={!ready || issue.isPending} onClick={() => setConfirming(true)} data-testid="issue-submit">
              {issue.isPending ? <Loader2Icon className="size-4 animate-spin" aria-hidden /> : null}
              {t("issue.submit")}
            </Button>
            {issue.isPending ? (
              <span role="status" className="text-sm text-muted-foreground">
                {t("issue.working")}
              </span>
            ) : null}
          </div>
          {issue.error ? (
            <p role="alert" className="text-sm font-medium text-destructive">
              {errorMessage(issue.error, t("actions.failed"))}
            </p>
          ) : null}
        </CardContent>
      </Card>
      {issue.data ? <IssueResult result={issue.data} names={new Map((roster.data ?? []).map((s) => [s.studentId, s.displayName] as const))} /> : null}
      {confirming ? (
        <ConfirmDialog
          title={t("issue.confirmTitle")}
          description={caps.secondSignatureRequired ? t("issue.confirmSecond") : t("issue.confirm")}
          confirmLabel={t("issue.submit")}
          destructive={false}
          pending={issue.isPending}
          onConfirm={send}
          onClose={() => setConfirming(false)}
        />
      ) : null}
    </div>
  );
}

/** What happened for each student, in the API's order. */
export function IssueResult({ result, names }: { result: ClassIssueResult; names: ReadonlyMap<string, string> }) {
  const t = useTranslations("school.reportcards");
  return (
    <section aria-labelledby="issue-result-title" className="flex flex-col gap-3" data-testid="issue-result">
      <h2 id="issue-result-title" className="text-lg font-bold">
        {t("issue.result")}
      </h2>
      <ul role="status" className="flex flex-wrap gap-2">
        {outcomeCounts(result.items).map(({ outcome, count }) => (
          <li key={outcome} className="rounded-full bg-accent px-3 py-1 text-sm font-semibold text-accent-foreground">
            {t("issue.count", { outcome: t(`issue.outcomes.${outcome}`), count })}
          </li>
        ))}
      </ul>
      <ul className="flex flex-col divide-y rounded-2xl border">
        {result.items.map((item) => (
          <li key={item.studentId} className="flex flex-wrap items-center justify-between gap-2 px-4 py-2 text-sm">
            <span className="min-w-0 font-semibold break-words">{names.get(item.studentId) ?? t("registry.unknownStudent")}</span>
            <span className="text-muted-foreground">{t(`issue.outcomes.${item.outcome}`)}</span>
          </li>
        ))}
      </ul>
    </section>
  );
}
