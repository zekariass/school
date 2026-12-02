"use client";

import { BookMarkedIcon, LayersIcon, ListTreeIcon, TargetIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { FormField } from "@/components/console/form-field";
import { SelectField } from "@/components/school/fields";
import { ConfirmDialog } from "@/components/school/confirm-dialog";
import { FormDialog } from "@/components/school/form-dialog";
import { Input } from "@/components/ui/input";
import { errorMessage } from "@/lib/console/errors";
import {
  ck,
  createLevel,
  createObjective,
  createSubject,
  createTopic,
  deleteLevel,
  deleteObjective,
  deleteSubject,
  deleteTopic,
  updateLevel,
  updateObjective,
  updateSubject,
  updateTopic,
} from "@/lib/curriculum/queries";
import { compactTexts, parseWholeNumber, textsProblem } from "@/lib/curriculum/text";
import { LIMITS, OBJECTIVE_TYPES, type Level, type Objective, type ObjectiveType, type Subject, type Topic } from "@/lib/curriculum/types";
import { contentCodeValid } from "@/lib/curriculum/versions";
import { LanguageTexts } from "./language-texts";
import { useCurriculumSubmit } from "./use-submit";

interface Common {
  versionId: string;
  /** The languages the rest of the version is written in: offered first. */
  languages: readonly string[];
  onClose: () => void;
}

/** A sequence field: a whole number, 1 or more is the usual, the API only wants a number. */
function useSequence(initial: number) {
  const [text, setText] = useState(String(initial));
  const value = parseWholeNumber(text);
  const problem: "required" | "invalid" | null = value === undefined ? "required" : Number.isNaN(value) || value < 0 ? "invalid" : null;
  return { text, setText, value: value as number, problem };
}

function SequenceField({ sequence, show }: { sequence: ReturnType<typeof useSequence>; show: boolean }) {
  const t = useTranslations("console.curriculum.content");
  return (
    <FormField label={t("sequence")} hint={t("sequenceHint")} error={show && sequence.problem ? t(`errors.${sequence.problem}`) : null}>
      {(props) => <Input {...props} inputMode="numeric" value={sequence.text} onChange={(e) => sequence.setText(e.target.value)} className="max-w-32" />}
    </FormField>
  );
}

// --- levels -------------------------------------------------------------------------------------------------------------

export function LevelDialog({ versionId, languages, level, suggestedSequence, onClose }: Common & { level?: Level; suggestedSequence: number }) {
  const t = useTranslations("console.curriculum.content");
  const [code, setCode] = useState("");
  const [name, setName] = useState<Record<string, string>>({ ...(level?.name ?? {}) });
  const sequence = useSequence(level?.sequence ?? suggestedSequence);
  const [ageMin, setAgeMin] = useState(level?.typicalAgeMin === undefined ? "" : String(level.typicalAgeMin));
  const [ageMax, setAgeMax] = useState(level?.typicalAgeMax === undefined ? "" : String(level.typicalAgeMax));
  const [show, setShow] = useState(false);
  const min = parseWholeNumber(ageMin);
  const max = parseWholeNumber(ageMax);
  const agesProblem = Number.isNaN(min) || Number.isNaN(max) || (min !== undefined && max !== undefined && max < min) || (min === undefined) !== (max === undefined);
  const codeProblem = level ? null : code === "" ? "required" : !contentCodeValid(code, LIMITS.code) ? "codeInvalid" : null;
  const nameProblem = textsProblem(name, LIMITS.name);

  const save = useCurriculumSubmit({
    mutationFn: async (_: void, key) => {
      const ages = min !== undefined && max !== undefined ? { typicalAgeMin: min, typicalAgeMax: max } : {};
      if (level) {
        return updateLevel(level.id, { name: compactTexts(name), sequence: sequence.value, ...(ages.typicalAgeMin !== undefined ? ages : { clearAges: true }) });
      }
      return createLevel(versionId, { code, name: compactTexts(name), sequence: sequence.value, ...ages }, key);
    },
    invalidate: [ck.content(versionId), ck.version(versionId)],
    successMessage: level ? t("level.updated") : t("level.created"),
    onSuccess: onClose,
  });

  return (
    <FormDialog
      icon={LayersIcon}
      title={level ? t("level.editTitle") : t("level.createTitle")}
      description={t("level.help")}
      pending={save.isPending}
      error={save.isError ? errorMessage(save.error, t("failed")) : null}
      onClose={onClose}
      onSubmit={() => {
        setShow(true);
        if (codeProblem || nameProblem || sequence.problem || agesProblem) return;
        save.mutate();
      }}
    >
      {level ? null : (
        <FormField label={t("code")} hint={t("codeHint")} error={show && codeProblem ? t(`errors.${codeProblem}`) : null}>
          {(props) => <Input {...props} value={code} maxLength={LIMITS.code} onChange={(e) => setCode(e.target.value)} autoComplete="off" />}
        </FormField>
      )}
      <LanguageTexts label={(language) => t("level.name", { language })} values={name} onChange={setName} defaults={languages} max={LIMITS.name} error={show && nameProblem ? t(`errors.${nameProblem}`) : null} />
      <SequenceField sequence={sequence} show={show} />
      <div className="grid gap-4 sm:grid-cols-2">
        <FormField label={t("level.ageMin")} error={show && agesProblem ? t("level.agesInvalid") : null}>
          {(props) => <Input {...props} inputMode="numeric" value={ageMin} onChange={(e) => setAgeMin(e.target.value)} />}
        </FormField>
        <FormField label={t("level.ageMax")}>{(props) => <Input {...props} inputMode="numeric" value={ageMax} onChange={(e) => setAgeMax(e.target.value)} />}</FormField>
      </div>
    </FormDialog>
  );
}

// --- subjects -----------------------------------------------------------------------------------------------------------

export function SubjectDialog({ versionId, languages, subject, onClose }: Common & { subject?: Subject }) {
  const t = useTranslations("console.curriculum.content");
  const [code, setCode] = useState("");
  const [name, setName] = useState<Record<string, string>>({ ...(subject?.name ?? {}) });
  const [show, setShow] = useState(false);
  const codeProblem = subject ? null : code === "" ? "required" : !contentCodeValid(code, LIMITS.code) ? "codeInvalid" : null;
  const nameProblem = textsProblem(name, LIMITS.name);
  const save = useCurriculumSubmit({
    mutationFn: async (_: void, key) => (subject ? updateSubject(subject.id, { name: compactTexts(name) }) : createSubject(versionId, { code, name: compactTexts(name) }, key)),
    invalidate: [ck.content(versionId), ck.version(versionId)],
    successMessage: subject ? t("subject.updated") : t("subject.created"),
    onSuccess: onClose,
  });
  return (
    <FormDialog
      icon={BookMarkedIcon}
      title={subject ? t("subject.editTitle") : t("subject.createTitle")}
      description={t("subject.help")}
      pending={save.isPending}
      error={save.isError ? errorMessage(save.error, t("failed")) : null}
      onClose={onClose}
      onSubmit={() => {
        setShow(true);
        if (codeProblem || nameProblem) return;
        save.mutate();
      }}
    >
      {subject ? null : (
        <FormField label={t("code")} hint={t("codeHint")} error={show && codeProblem ? t(`errors.${codeProblem}`) : null}>
          {(props) => <Input {...props} value={code} maxLength={LIMITS.code} onChange={(e) => setCode(e.target.value)} autoComplete="off" />}
        </FormField>
      )}
      <LanguageTexts label={(language) => t("subject.name", { language })} values={name} onChange={setName} defaults={languages} max={LIMITS.name} error={show && nameProblem ? t(`errors.${nameProblem}`) : null} />
    </FormDialog>
  );
}

// --- topics -------------------------------------------------------------------------------------------------------------

/** Where a new topic goes: its subject and level (and its parent), none of which can change later (delete and add again). */
export interface TopicPlace {
  subjectId: string;
  levelId: string;
  parentTopicId?: string;
}

export function TopicDialog({ versionId, languages, topic, place, suggestedSequence, onClose }: Common & { topic?: Topic; place?: TopicPlace; suggestedSequence: number }) {
  const t = useTranslations("console.curriculum.content");
  const [code, setCode] = useState(topic?.code ?? "");
  const [title, setTitle] = useState<Record<string, string>>({ ...(topic?.title ?? {}) });
  const sequence = useSequence(topic?.sequence ?? suggestedSequence);
  const [show, setShow] = useState(false);
  const codeProblem = code !== "" && !contentCodeValid(code, LIMITS.longCode) ? "codeInvalid" : null;
  const titleProblem = textsProblem(title, LIMITS.name);
  const save = useCurriculumSubmit({
    mutationFn: async (_: void, key) =>
      topic
        ? updateTopic(topic.id, { title: compactTexts(title), sequence: sequence.value, ...(code !== (topic.code ?? "") && code !== "" ? { code } : {}) })
        : createTopic(versionId, { ...place!, title: compactTexts(title), sequence: sequence.value, ...(code ? { code } : {}) }, key),
    invalidate: [ck.content(versionId), ck.version(versionId)],
    successMessage: topic ? t("topic.updated") : t("topic.created"),
    onSuccess: onClose,
  });
  return (
    <FormDialog
      icon={ListTreeIcon}
      title={topic ? t("topic.editTitle") : place?.parentTopicId ? t("topic.createChildTitle") : t("topic.createTitle")}
      description={t("topic.help")}
      pending={save.isPending}
      error={save.isError ? errorMessage(save.error, t("failed")) : null}
      onClose={onClose}
      onSubmit={() => {
        setShow(true);
        if (codeProblem || titleProblem || sequence.problem) return;
        save.mutate();
      }}
    >
      <FormField label={t("topic.code")} hint={t("topic.codeHint")} error={show && codeProblem ? t(`errors.${codeProblem}`) : null}>
        {(props) => <Input {...props} value={code} maxLength={LIMITS.longCode} onChange={(e) => setCode(e.target.value)} autoComplete="off" />}
      </FormField>
      <LanguageTexts label={(language) => t("topic.title", { language })} values={title} onChange={setTitle} defaults={languages} max={LIMITS.name} error={show && titleProblem ? t(`errors.${titleProblem}`) : null} />
      <SequenceField sequence={sequence} show={show} />
    </FormDialog>
  );
}

// --- objectives ---------------------------------------------------------------------------------------------------------

export function ObjectiveDialog({ versionId, languages, topicId, objective, suggestedSequence, onClose }: Common & { topicId: string; objective?: Objective; suggestedSequence: number }) {
  const t = useTranslations("console.curriculum.content");
  const tType = useTranslations("console.curriculum.objectiveType");
  const [code, setCode] = useState(objective?.code ?? "");
  const [description, setDescription] = useState<Record<string, string>>({ ...(objective?.description ?? {}) });
  const [type, setType] = useState<ObjectiveType>(objective?.objectiveType ?? "OBJECTIVE");
  const [reference, setReference] = useState(objective?.standardReference ?? "");
  const sequence = useSequence(suggestedSequence);
  const [show, setShow] = useState(false);
  const codeProblem = code !== "" && !contentCodeValid(code, LIMITS.longCode) ? "codeInvalid" : null;
  const descriptionProblem = textsProblem(description, LIMITS.description);
  const referenceProblem = [...reference.trim()].length > LIMITS.standardReference ? "tooLong" : null;
  const save = useCurriculumSubmit({
    mutationFn: async (_: void, key) =>
      objective
        ? updateObjective(objective.id, {
            description: compactTexts(description),
            objectiveType: type,
            standardReference: reference.trim(),
            ...(code !== (objective.code ?? "") && code !== "" ? { code } : {}),
          })
        : createObjective(
            versionId,
            { topicId, description: compactTexts(description), objectiveType: type, sequence: sequence.value, ...(code ? { code } : {}), ...(reference.trim() ? { standardReference: reference.trim() } : {}) },
            key,
          ),
    invalidate: [ck.content(versionId), ck.version(versionId)],
    successMessage: objective ? t("objective.updated") : t("objective.created"),
    onSuccess: onClose,
  });
  return (
    <FormDialog
      icon={TargetIcon}
      title={objective ? t("objective.editTitle") : t("objective.createTitle")}
      description={t("objective.help")}
      pending={save.isPending}
      error={save.isError ? errorMessage(save.error, t("failed")) : null}
      onClose={onClose}
      onSubmit={() => {
        setShow(true);
        if (codeProblem || descriptionProblem || referenceProblem || (!objective && sequence.problem)) return;
        save.mutate();
      }}
      className="sm:max-w-xl"
    >
      <FormField label={t("objective.code")} hint={t("objective.codeHint")} error={show && codeProblem ? t(`errors.${codeProblem}`) : null}>
        {(props) => <Input {...props} value={code} maxLength={LIMITS.longCode} onChange={(e) => setCode(e.target.value)} autoComplete="off" />}
      </FormField>
      <LanguageTexts
        label={(language) => t("objective.description", { language })}
        values={description}
        onChange={setDescription}
        defaults={languages}
        max={LIMITS.description}
        multiline
        error={show && descriptionProblem ? t(`errors.${descriptionProblem}`) : null}
      />
      <SelectField label={t("objective.type")} value={type} onChange={(v) => setType(v as ObjectiveType)} options={OBJECTIVE_TYPES.map((value) => ({ value, label: tType(value) }))} />
      <FormField label={t("objective.reference")} hint={t("objective.referenceHint")} error={show && referenceProblem ? t("errors.tooLong") : null}>
        {(props) => <Input {...props} value={reference} maxLength={LIMITS.standardReference} onChange={(e) => setReference(e.target.value)} />}
      </FormField>
      {objective ? null : <SequenceField sequence={sequence} show={show} />}
    </FormDialog>
  );
}

// --- deleting -----------------------------------------------------------------------------------------------------------

export type DeleteTarget = { kind: "level"; id: string } | { kind: "subject"; id: string } | { kind: "topic"; id: string } | { kind: "objective"; id: string };

/** A row is deleted only while its version is a DRAFT and nothing refers to it (the API answers 409 `curriculum.in_use` otherwise). */
export function DeleteContentDialog({ versionId, target, onClose }: { versionId: string; target: DeleteTarget; onClose: () => void }) {
  const t = useTranslations("console.curriculum.content.delete");
  const remove = useCurriculumSubmit({
    mutationFn: async () => {
      switch (target.kind) {
        case "level":
          return deleteLevel(target.id);
        case "subject":
          return deleteSubject(target.id);
        case "topic":
          return deleteTopic(target.id);
        case "objective":
          return deleteObjective(target.id);
      }
    },
    invalidate: [ck.content(versionId), ck.version(versionId)],
    successMessage: t("done"),
    onSuccess: onClose,
  });
  return (
    <ConfirmDialog
      title={t(`${target.kind}.title`)}
      description={t(`${target.kind}.body`)}
      confirmLabel={t("confirm")}
      pending={remove.isPending}
      error={remove.isError ? errorMessage(remove.error, t("failed")) : null}
      onConfirm={() => remove.mutate()}
      onClose={onClose}
    />
  );
}
