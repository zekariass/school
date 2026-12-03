"use client";

import { GaugeIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { FormField } from "@/components/console/form-field";
import { SelectField } from "@/components/school/fields";
import { FormDialog } from "@/components/school/form-dialog";
import { Textarea } from "@/components/ui/textarea";
import { ApiRequestError } from "@/lib/api-error";
import { errorMessage } from "@/lib/console/errors";
import { cleanNote, isMasteryLevel } from "@/lib/curriculum/mastery";
import { recordMastery } from "@/lib/curriculum/queries";
import { LIMITS, MASTERY_LEVELS, type MasteryLevel, type Objective } from "@/lib/curriculum/types";
import { ObjectivePicker } from "./objective-picker";
import { useCurriculumSubmit } from "./use-submit";

/**
 * A teacher records where a student stands on one objective. The API refuses everybody who may not decide (an
 * administrator, an assistant, a teacher of another class or subject) with one and the same answer, and the dialog shows
 * one fixed sentence for it: it never says which rule applied. Nothing typed here (the level, the note) goes anywhere but
 * the one request; the dialog is gone from memory when it closes.
 */
export function RecordMasteryDialog({
  schoolId,
  studentId,
  studentName,
  onClose,
}: {
  schoolId: string;
  studentId: string;
  /** Shown in the title only (never in an address). */
  studentName: string;
  onClose: () => void;
}) {
  const t = useTranslations("school.curriculum.record");
  const tLevel = useTranslations("school.curriculum.level");
  const [objectives, setObjectives] = useState<Objective[]>([]);
  const [level, setLevel] = useState("");
  const [note, setNote] = useState("");
  const [show, setShow] = useState(false);

  const objective = objectives[0];
  const noteTooLong = [...note.trim()].length > LIMITS.basisNote;
  const save = useCurriculumSubmit({
    mutationFn: async (_: void, key) => recordMastery(schoolId, { studentId, objectiveId: objective!.id, level: level as MasteryLevel, basisNote: cleanNote(note) }, key),
    invalidate: [["curriculum", schoolId, "student", studentId]],
    successMessage: t("saved"),
    onSuccess: onClose,
  });

  const refused = save.error instanceof ApiRequestError && save.error.status === 403 && save.error.problem?.code === "curriculum.mastery_denied";

  return (
    <FormDialog
      icon={GaugeIcon}
      title={t("title", { name: studentName })}
      description={t("help")}
      submitLabel={t("submit")}
      pending={save.isPending}
      error={save.isError ? (refused ? t("denied") : errorMessage(save.error, t("failed"))) : null}
      onClose={onClose}
      onSubmit={() => {
        setShow(true);
        if (!objective || !isMasteryLevel(level) || noteTooLong) return;
        save.mutate();
      }}
      className="sm:max-w-2xl"
    >
      <ObjectivePicker schoolId={schoolId} selected={objectives} onChange={setObjectives} mode="single" />
      {show && !objective ? (
        <p role="alert" className="text-sm font-medium text-destructive">
          {t("objectiveRequired")}
        </p>
      ) : null}
      <SelectField
        label={t("level")}
        value={level}
        onChange={setLevel}
        placeholder={t("chooseLevel")}
        error={show && !isMasteryLevel(level) ? t("levelRequired") : null}
        options={MASTERY_LEVELS.map((value) => ({ value, label: tLevel(value) }))}
      />
      <FormField label={t("note")} hint={t("noteHint", { count: [...note.trim()].length, max: LIMITS.basisNote })} error={noteTooLong ? t("noteTooLong") : null}>
        {(props) => <Textarea {...props} rows={3} value={note} onChange={(e) => setNote(e.target.value)} />}
      </FormField>
    </FormDialog>
  );
}
