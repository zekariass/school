"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { FileBadgeIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { toast } from "sonner";
import { StudentSelect } from "@/components/fees/student-select";
import { CheckboxField, SelectField } from "@/components/school/fields";
import { FormDialog } from "@/components/school/form-dialog";
import { useSchool } from "@/components/school/school-context";
import { errorMessage } from "@/lib/console/errors";
import { DOCUMENTS_GC_MS, prepareTranscript, PURPOSES, rk, type DocumentCapabilities, type TranscriptBody, type TranscriptPurpose } from "@/lib/reportcards/queries";
import { fetchYears, sk } from "@/lib/school/queries";
import { PrintChoices } from "./parts";
import { useKeyTracker, useTemplates } from "./use-reportcards";

/**
 * Prepares a transcript: it always waits for a second person's signature. Used for a new one, for one that replaces an issued
 * transcript and to answer a family's request (then the student is fixed).
 */
export function TranscriptDialog({
  caps,
  student: fixed,
  purpose: initialPurpose,
  replacesDocumentId,
  requestId,
  onClose,
}: {
  caps: DocumentCapabilities;
  student?: { id: string; name: string };
  purpose?: TranscriptPurpose;
  replacesDocumentId?: string;
  requestId?: string;
  onClose: () => void;
}) {
  const t = useTranslations("school.reportcards");
  const { school } = useSchool();
  const queryClient = useQueryClient();
  const keys = useKeyTracker();
  const templates = useTemplates(school.id);
  const years = useQuery({ queryKey: sk.years(school.id), queryFn: () => fetchYears(school.id), staleTime: 5 * 60_000, gcTime: DOCUMENTS_GC_MS });
  const [student, setStudent] = useState(fixed ?? null);
  const [purpose, setPurpose] = useState<string>(initialPurpose ?? "");
  const [chosenYears, setChosenYears] = useState<readonly string[]>([]);
  const [templateId, setTemplateId] = useState("");
  const [language, setLanguage] = useState("");
  const [tried, setTried] = useState(false);
  const prepare = useMutation({
    gcTime: 0,
    mutationFn: ({ studentId, body }: { studentId: string; body: TranscriptBody }) => prepareTranscript(school.id, studentId, body, keys.keyFor({ studentId, body })),
    onSuccess: () => {
      keys.done();
      toast.success(t("transcript.done"));
      onClose();
      return queryClient.invalidateQueries({ queryKey: rk.school(school.id) });
    },
  });

  return (
    <FormDialog
      icon={FileBadgeIcon}
      title={replacesDocumentId ? t("transcript.replaceTitle") : t("transcript.title")}
      description={replacesDocumentId ? t("transcript.replaceBody") : t("transcript.body")}
      submitLabel={t("transcript.prepare")}
      pending={prepare.isPending}
      error={prepare.error ? errorMessage(prepare.error, t("actions.failed")) : null}
      onSubmit={() => {
        setTried(true);
        if (!student || !purpose) return;
        prepare.mutate({
          studentId: student.id,
          body: {
            purpose: purpose as TranscriptPurpose,
            academicYearIds: chosenYears.length ? [...chosenYears] : undefined,
            templateId: templateId || undefined,
            language: language || undefined,
            replacesDocumentId,
            requestId,
          },
        });
      }}
      onClose={onClose}
    >
      {fixed ? (
        <p className="text-sm font-semibold break-words">{fixed.name}</p>
      ) : (
        <StudentSelect label={t("transcript.student")} value={student} onChange={setStudent} anyStatus error={tried && !student ? t("transcript.studentRequired") : null} />
      )}
      <SelectField
        label={t("transcript.purpose")}
        value={purpose}
        onChange={setPurpose}
        options={PURPOSES.map((v) => ({ value: v, label: t(`purpose.${v}`) }))}
        error={tried && !purpose ? t("transcript.purposeRequired") : null}
      />
      <fieldset className="flex flex-col gap-1">
        <legend className="text-sm font-medium">{t("transcript.years")}</legend>
        <p className="text-sm text-muted-foreground">{t("transcript.yearsHelp")}</p>
        {(years.data ?? []).map((year) => (
          <CheckboxField
            key={year.id}
            label={year.name}
            checked={chosenYears.includes(year.id)}
            onChange={(checked) => setChosenYears((list) => (checked ? [...list, year.id] : list.filter((id) => id !== year.id)))}
          />
        ))}
      </fieldset>
      <PrintChoices
        type="TRANSCRIPT"
        templates={templates.data ?? []}
        languages={caps.languages}
        templateId={templateId}
        language={language}
        onTemplate={setTemplateId}
        onLanguage={setLanguage}
      />
    </FormDialog>
  );
}
