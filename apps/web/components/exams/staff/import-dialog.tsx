"use client";

import { useMutation, useQueryClient } from "@tanstack/react-query";
import { FileUpIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { toast } from "sonner";
import { FormField } from "@/components/console/form-field";
import { FormDialog } from "@/components/school/form-dialog";
import { Input } from "@/components/ui/input";
import { Textarea } from "@/components/ui/textarea";
import { errorMessage } from "@/lib/console/errors";
import { exampleCsv, importCode, MAX_CSV_CHARS } from "@/lib/exams/staff/bank-form";
import { importQuestions } from "@/lib/exams/staff/bank-queries";
import { exk } from "@/lib/exams/staff/keys";
import type { ImportResult } from "@/lib/exams/staff/types";
import { useKeyTracker } from "./use-banks";

/**
 * Questions from a CSV file or pasted text. The file is read in the browser and sent as text; the API takes all of it or none
 * and answers with line numbers and codes. What is pasted holds solutions: it lives in this dialog only.
 */
export function ImportDialog({ schoolId, bankId, onClose }: { schoolId: string; bankId: string; onClose: () => void }) {
  const t = useTranslations("school.questionBanks.import");
  const queryClient = useQueryClient();
  const keys = useKeyTracker();
  const [csv, setCsv] = useState("");
  const [result, setResult] = useState<ImportResult | null>(null);
  const [error, setError] = useState<string | null>(null);

  const send = useMutation({
    gcTime: 0,
    mutationFn: () => importQuestions(schoolId, bankId, csv, keys.keyFor(csv)),
    onSuccess: async (answer) => {
      keys.done();
      if (answer.problems.length > 0) {
        setResult(answer);
        return;
      }
      toast.success(t("done", { count: answer.imported }));
      await queryClient.invalidateQueries({ queryKey: exk.banks(schoolId) });
      onClose();
    },
    onError: (caught) => setError(errorMessage(caught, t("failed"))),
  });

  async function readFile(file: File | undefined) {
    if (!file) return;
    setResult(null);
    setError(file.size > MAX_CSV_CHARS * 4 ? t("tooLong") : null);
    if (file.size <= MAX_CSV_CHARS * 4) setCsv(await file.text());
  }

  return (
    <FormDialog
      icon={FileUpIcon}
      title={t("title")}
      description={t("help")}
      submitLabel={t("submit")}
      pending={send.isPending}
      error={error}
      onClose={onClose}
      className="sm:max-w-2xl"
      onSubmit={() => {
        setError(null);
        setResult(null);
        if (!csv.trim()) setError(t("empty"));
        else if (csv.length > MAX_CSV_CHARS) setError(t("tooLong"));
        else send.mutate();
      }}
    >
      <details className="rounded-xl bg-muted p-3 text-sm">
        <summary className="min-h-6 cursor-pointer font-semibold">{t("formatTitle")}</summary>
        <p className="mt-2">{t("format")}</p>
        <pre className="mt-2 overflow-x-auto rounded-lg bg-card p-2 text-xs" dir="ltr">
          {exampleCsv({ question: t("exampleQuestion"), first: t("exampleFirst"), second: t("exampleSecond") })}
        </pre>
      </details>
      <FormField label={t("file")}>{(props) => <Input {...props} type="file" accept=".csv,text/csv" onChange={(e) => void readFile(e.target.files?.[0])} />}</FormField>
      <FormField label={t("text")}>
        {(props) => (
          <Textarea
            {...props}
            rows={8}
            dir="ltr"
            autoComplete="off"
            spellCheck={false}
            className="font-mono text-xs"
            value={csv}
            onChange={(e) => {
              setCsv(e.target.value);
              setResult(null);
            }}
          />
        )}
      </FormField>
      {result ? (
        <div role="alert" className="flex flex-col gap-1 rounded-2xl bg-destructive/10 p-3 text-sm text-destructive" data-testid="import-problems">
          <p className="font-semibold">{t("nothingImported")}</p>
          <ul className="max-h-48 overflow-y-auto">
            {result.problems.map((problem, index) => (
              <li key={`${problem.line}-${index}`}>
                {problem.line > 0 ? `${t("line", { line: problem.line })}: ` : ""}
                {t(`codes.${importCode(problem.code)}`)}
              </li>
            ))}
          </ul>
        </div>
      ) : null}
    </FormDialog>
  );
}
