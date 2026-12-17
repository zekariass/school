"use client";

import { useMutation, useQueryClient } from "@tanstack/react-query";
import { CheckCircle2Icon, DownloadIcon, FileCheck2Icon, FileUpIcon, ListChecksIcon, TriangleAlertIcon, UploadIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useRef, useState } from "react";
import { toast } from "sonner";
import { useFormatInstant } from "@/components/calendar-preference";
import { ErrorNotice, LoadingRows } from "@/components/console/states";
import { StatTile } from "@/components/school/stat-tile";
import { Button } from "@/components/ui/button";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { errorMessage } from "@/lib/console/errors";
import { checkImportFile, csvTemplate, IMPORT_KINDS, summarizeImport, textDigest } from "@/lib/curriculum/import";
import { ck, importCsv } from "@/lib/curriculum/queries";
import type { ImportReport, PlatformVersion } from "@/lib/curriculum/types";
import { type VersionRules } from "@/lib/curriculum/versions";
import { useImportRuns } from "./use-curriculum";

interface Chosen {
  file: File;
  /** Fingerprint of the text at the check: a commit refuses a file that changed since. */
  digest: string | null;
}

/**
 * The CSV import of one version: choose a file, check it first (a dry run writes nothing and lists the problems row by
 * row), then commit. A commit writes everything or nothing. The file's text is read for one call and dropped: only its name
 * and size stay in this component's state, and the API keeps only the file's hash and the counts.
 */
export function ImportPanel({ version, rules, languages }: { version: PlatformVersion; rules: VersionRules; languages: readonly string[] }) {
  const t = useTranslations("console.curriculum.import");
  const queryClient = useQueryClient();
  const input = useRef<HTMLInputElement>(null);
  const [chosen, setChosen] = useState<Chosen | null>(null);
  const [fileError, setFileError] = useState<string | null>(null);
  const [report, setReport] = useState<ImportReport | null>(null);
  const [staleFile, setStaleFile] = useState(false);

  const run = useMutation({
    gcTime: 0,
    mutationFn: async ({ dryRun }: { dryRun: boolean }) => {
      if (!chosen) throw new Error("no file");
      const text = await chosen.file.text();
      const digest = await textDigest(text);
      if (!dryRun && chosen.digest !== null && digest !== chosen.digest) return { stale: true as const };
      const result = await importCsv(version.id, text, dryRun);
      return { stale: false as const, result, digest, dryRun };
    },
    onSuccess: async (outcome) => {
      if (outcome.stale) {
        setStaleFile(true);
        setReport(null);
        return;
      }
      setStaleFile(false);
      setReport(outcome.result);
      if (outcome.dryRun) setChosen((c) => (c ? { ...c, digest: outcome.digest } : c));
      if (outcome.result.committed) {
        toast.success(t("committed"));
        await Promise.all([ck.content(version.id), ck.versionsAll].map((queryKey) => queryClient.invalidateQueries({ queryKey })));
        await queryClient.invalidateQueries({ queryKey: ck.imports(version.id) });
      }
    },
  });

  const summary = report ? summarizeImport(report) : null;
  const canCommit = rules.import && !!summary && summary.clean && !summary.committed && summary.rows > 0 && !run.isPending;

  const download = () => {
    const blob = new Blob([csvTemplate(languages)], { type: "text/csv;charset=utf-8" });
    const url = URL.createObjectURL(blob);
    const link = document.createElement("a");
    link.href = url;
    link.download = "curriculum-template.csv";
    link.click();
    URL.revokeObjectURL(url);
  };

  return (
    <div className="flex flex-col gap-6" data-testid="curriculum-import">
      {rules.import ? (
        <section aria-labelledby="cur-import-title" className="flex flex-col gap-4 rounded-3xl border bg-card p-4">
          <div className="flex flex-col gap-1">
            <h2 id="cur-import-title" className="text-lg font-bold">
              {t("title")}
            </h2>
            <p className="text-sm text-muted-foreground">{t("help")}</p>
          </div>
          <div className="flex flex-wrap items-center gap-2">
            <input
              ref={input}
              type="file"
              accept=".csv,.tsv,.txt,text/csv"
              className="sr-only"
              aria-label={t("choose")}
              data-testid="curriculum-import-file"
              onChange={(event) => {
                const file = event.target.files?.[0];
                event.target.value = "";
                setReport(null);
                setStaleFile(false);
                if (!file) return;
                const problem = checkImportFile(file);
                setFileError(problem ? t(`fileProblem.${problem}`) : null);
                setChosen(problem ? null : { file, digest: null });
              }}
            />
            <Button type="button" variant="outline" className="min-h-11" onClick={() => input.current?.click()}>
              <FileUpIcon aria-hidden />
              {chosen ? t("chooseAnother") : t("choose")}
            </Button>
            <Button type="button" variant="ghost" className="min-h-11" onClick={download}>
              <DownloadIcon aria-hidden />
              {t("template")}
            </Button>
          </div>
          {chosen ? (
            <p className="text-sm" data-testid="curriculum-import-chosen">
              {t("chosen", { name: chosen.file.name, kb: Math.max(1, Math.round(chosen.file.size / 1024)) })}
            </p>
          ) : null}
          {fileError ? (
            <p role="alert" className="text-sm font-medium text-destructive">
              {fileError}
            </p>
          ) : null}
          <div className="flex flex-wrap gap-2">
            <Button type="button" className="min-h-11" disabled={!chosen || run.isPending} onClick={() => run.mutate({ dryRun: true })} data-testid="curriculum-import-check">
              <ListChecksIcon aria-hidden />
              {run.isPending && run.variables?.dryRun ? t("checking") : t("check")}
            </Button>
            <Button type="button" className="min-h-11" variant="secondary" disabled={!canCommit} onClick={() => run.mutate({ dryRun: false })} data-testid="curriculum-import-commit">
              <UploadIcon aria-hidden />
              {run.isPending && run.variables?.dryRun === false ? t("committing") : t("commit")}
            </Button>
          </div>
          {!report ? <p className="text-sm text-muted-foreground">{t("checkFirst")}</p> : null}
          {staleFile ? (
            <p role="alert" className="rounded-xl bg-destructive/10 p-3 text-sm font-medium text-destructive">
              {t("fileChanged")}
            </p>
          ) : null}
          {run.isError ? (
            <p role="alert" className="rounded-xl bg-destructive/10 p-3 text-sm font-medium text-destructive">
              {errorMessage(run.error, t("failed"))}
            </p>
          ) : null}
        </section>
      ) : (
        <p role="note" className="rounded-2xl bg-muted p-3 text-sm" data-testid="curriculum-import-draft-only">
          {t("draftOnly")}
        </p>
      )}

      {report && summary ? <Report report={report} summary={summary} /> : null}
      <History versionId={version.id} />
    </div>
  );
}

function Report({ report, summary }: { report: ImportReport; summary: ReturnType<typeof summarizeImport> }) {
  const t = useTranslations("console.curriculum.import.report");
  return (
    <section aria-labelledby="cur-import-report" className="flex flex-col gap-4" data-testid="curriculum-import-report">
      <h2 id="cur-import-report" className="text-lg font-bold">
        {report.dryRun ? t("checked") : t("done")}
      </h2>
      {summary.clean ? (
        <p role="status" className="flex items-center gap-2 text-sm font-semibold text-meadow-800 dark:text-meadow-200">
          <CheckCircle2Icon aria-hidden className="size-5" />
          {summary.committed ? t("writtenAll") : t("noProblems", { rows: summary.rows })}
        </p>
      ) : (
        <p role="alert" className="flex items-center gap-2 text-sm font-semibold text-destructive">
          <TriangleAlertIcon aria-hidden className="size-5" />
          {t("problems", { count: summary.problems })}
        </p>
      )}
      <div className="grid gap-3 sm:grid-cols-3">
        <StatTile icon={FileCheck2Icon} tone="meadow" value={summary.created} label={report.dryRun ? t("created") : t("createdDone")} testId="curriculum-import-created" />
        <StatTile icon={FileCheck2Icon} tone="sky" value={summary.updated} label={report.dryRun ? t("updated") : t("updatedDone")} />
        <StatTile icon={FileCheck2Icon} tone="grape" value={summary.unchanged} label={t("unchanged")} />
      </div>
      <ul className="grid gap-2 text-sm sm:grid-cols-2">
        {IMPORT_KINDS.map((kind) => (
          <li key={kind} className="flex items-center justify-between gap-2 rounded-xl border px-3 py-2">
            <span className="font-medium">{t(`kind.${kind}`)}</span>
            <span className="text-muted-foreground">{t("tally", { created: report[kind].created, updated: report[kind].updated, unchanged: report[kind].unchanged })}</span>
          </li>
        ))}
      </ul>
      {report.problems.length > 0 ? (
        <div className="flex flex-col gap-2">
          <Table data-testid="curriculum-import-problems">
            <TableHeader>
              <TableRow>
                <TableHead>{t("line")}</TableHead>
                <TableHead>{t("column")}</TableHead>
                <TableHead>{t("code")}</TableHead>
                <TableHead>{t("message")}</TableHead>
              </TableRow>
            </TableHeader>
            <TableBody>
              {report.problems.map((problem, index) => (
                <TableRow key={`${problem.line}-${problem.code}-${index}`}>
                  <TableCell className="tabular-nums">{problem.line}</TableCell>
                  <TableCell className="font-mono text-xs">{problem.column ?? ""}</TableCell>
                  <TableCell className="font-mono text-xs">{problem.code}</TableCell>
                  <TableCell className="whitespace-normal">{problem.message}</TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
          {summary.unlisted > 0 ? <p className="text-sm text-muted-foreground">{t("moreProblems", { count: summary.unlisted })}</p> : null}
        </div>
      ) : null}
    </section>
  );
}

/** The commits made so far: when, how many rows and the fingerprint of the file (the API keeps no file). */
function History({ versionId }: { versionId: string }) {
  const t = useTranslations("console.curriculum.import.history");
  const formatInstant = useFormatInstant();
  const runs = useImportRuns(versionId);
  return (
    <section aria-labelledby="cur-import-history" className="flex flex-col gap-2">
      <h2 id="cur-import-history" className="text-lg font-bold">
        {t("title")}
      </h2>
      {runs.isPending ? <LoadingRows rows={2} /> : null}
      {runs.isError ? <ErrorNotice message={errorMessage(runs.error, t("failed"))} onRetry={() => void runs.refetch()} /> : null}
      {runs.isSuccess && runs.data.length === 0 ? <p className="text-sm text-muted-foreground">{t("none")}</p> : null}
      {runs.isSuccess && runs.data.length > 0 ? (
        <ul className="flex flex-col gap-1.5" data-testid="curriculum-import-history">
          {runs.data.map((run) => (
            <li key={run.id} className="flex flex-wrap items-center justify-between gap-2 rounded-2xl border bg-card p-3 text-sm">
              <span className="font-semibold">{formatInstant(run.importedAt)}</span>
              <span className="text-muted-foreground">{t("rows", { count: run.rowCount })}</span>
              <span className="font-mono text-xs text-muted-foreground" title={run.fileSha256}>
                {run.fileSha256.slice(0, 12)}
              </span>
            </li>
          ))}
        </ul>
      ) : null}
    </section>
  );
}
