"use client";

import { useMutation, useQueryClient } from "@tanstack/react-query";
import { HourglassIcon, PlusIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { toast } from "sonner";
import { FormField } from "@/components/console/form-field";
import { ErrorNotice, LoadingRows } from "@/components/console/states";
import { SelectField } from "@/components/school/fields";
import { FormDialog } from "@/components/school/form-dialog";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { errorMessage } from "@/lib/console/errors";
import { exk } from "@/lib/exams/staff/keys";
import { extraTimeValid } from "@/lib/exams/staff/sitting-form";
import { putAccommodation, removeAccommodation } from "@/lib/exams/staff/sitting-queries";
import type { ReasonCode } from "@/lib/exams/staff/types";
import { useAccommodations } from "./use-sitting";

const REASONS: readonly ReasonCode[] = ["LEARNING_SUPPORT", "LANGUAGE_SUPPORT", "ACCESS_NEED", "OTHER"];

/** Extra time per student, with a reason code only (never a diagnosis). Shown to those who manage the sitting. */
export function Accommodations({
  schoolId,
  classId,
  quizId,
  students,
  canAdd,
}: {
  schoolId: string;
  classId: string;
  quizId: string;
  /** The class, from the live status. */
  students: readonly { studentId: string; studentName?: string }[];
  canAdd: boolean;
}) {
  const t = useTranslations("school.exams.extraTime");
  const queryClient = useQueryClient();
  const query = useAccommodations(schoolId, classId, quizId, true);
  const [adding, setAdding] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const remove = useMutation({
    gcTime: 0,
    mutationFn: (studentId: string) => removeAccommodation(schoolId, classId, quizId, studentId),
    onSuccess: async () => {
      toast.success(t("saved"));
      await queryClient.invalidateQueries({ queryKey: exk.accommodations(schoolId, quizId) });
    },
    onError: (caught) => setError(errorMessage(caught, t("failed"))),
  });

  return (
    <section aria-labelledby="exam-extra-time" className="flex flex-col gap-2" data-testid="accommodations">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h5 id="exam-extra-time" className="font-bold">
          {t("title")}
        </h5>
        {canAdd ? (
          <Button type="button" variant="outline" size="sm" onClick={() => setAdding(true)} data-testid="accommodation-add">
            <PlusIcon aria-hidden />
            {t("add")}
          </Button>
        ) : null}
      </div>
      {query.isPending ? (
        <LoadingRows rows={1} />
      ) : query.isError ? (
        <ErrorNotice message={errorMessage(query.error, t("loadFailed"))} onRetry={() => void query.refetch()} />
      ) : query.data.length === 0 ? (
        <p className="text-sm text-muted-foreground">{t("none")}</p>
      ) : (
        <ul className="flex flex-col gap-2">
          {query.data.map((item) => (
            <li key={item.studentId} className="flex flex-wrap items-center gap-3 rounded-xl border bg-card px-3 py-2">
              <span className="min-w-0 flex-1 font-semibold break-words">{item.studentName ?? t("unnamed")}</span>
              <span className="text-sm">
                {t("percent", { percent: item.extraTimePct })} · {t(`reasons.${item.reasonCode}`)}
              </span>
              {item.canRemove ? (
                <Button
                  data-testid="accommodation-remove"
                  type="button"
                  variant="ghost"
                  size="sm"
                  disabled={remove.isPending}
                  onClick={() => {
                    setError(null);
                    remove.mutate(item.studentId);
                  }}
                >
                  {t("remove")}
                </Button>
              ) : null}
            </li>
          ))}
        </ul>
      )}
      {error ? (
        <p role="alert" className="text-sm font-medium text-destructive">
          {error}
        </p>
      ) : null}
      {adding ? <AddDialog schoolId={schoolId} classId={classId} quizId={quizId} students={students} onClose={() => setAdding(false)} /> : null}
    </section>
  );
}

function AddDialog({
  schoolId,
  classId,
  quizId,
  students,
  onClose,
}: {
  schoolId: string;
  classId: string;
  quizId: string;
  students: readonly { studentId: string; studentName?: string }[];
  onClose: () => void;
}) {
  const t = useTranslations("school.exams.extraTime");
  const queryClient = useQueryClient();
  const [studentId, setStudentId] = useState("");
  const [percent, setPercent] = useState("25");
  const [reason, setReason] = useState<ReasonCode>("LEARNING_SUPPORT");
  const [tried, setTried] = useState(false);
  const [error, setError] = useState<string | null>(null);

  const save = useMutation({
    gcTime: 0,
    mutationFn: () => putAccommodation(schoolId, classId, quizId, studentId, { extraTimePct: Number(percent), reasonCode: reason }),
    onSuccess: async () => {
      toast.success(t("saved"));
      await queryClient.invalidateQueries({ queryKey: exk.sittingAll(schoolId, quizId) });
      onClose();
    },
    onError: (caught) => setError(errorMessage(caught, t("failed"))),
  });

  return (
    <FormDialog
      icon={HourglassIcon}
      title={t("add")}
      description={t("help")}
      pending={save.isPending}
      error={error}
      onClose={onClose}
      onSubmit={() => {
        setError(null);
        setTried(true);
        if (studentId && extraTimeValid(percent)) save.mutate();
      }}
    >
      <SelectField
        label={t("student")}
        value={studentId}
        onChange={setStudentId}
        options={students.map((s) => ({ value: s.studentId, label: s.studentName ?? t("unnamed") }))}
        placeholder={t("choose")}
        error={tried && !studentId ? t("studentRequired") : null}
      />
      <FormField label={t("percentLabel")} error={tried && !extraTimeValid(percent) ? t("percentInvalid") : null}>
        {(props) => <Input {...props} inputMode="numeric" className="max-w-32" value={percent} onChange={(e) => setPercent(e.target.value)} />}
      </FormField>
      <SelectField label={t("reason")} value={reason} onChange={(value) => setReason(value as ReasonCode)} options={REASONS.map((value) => ({ value, label: t(`reasons.${value}`) }))} />
    </FormDialog>
  );
}
