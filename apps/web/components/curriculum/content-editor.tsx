"use client";

import { PencilIcon, PlusIcon, Trash2Icon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useState } from "react";
import { EmptyNotice, ErrorNotice, LoadingRows } from "@/components/console/states";
import { SelectField } from "@/components/school/fields";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { errorMessage } from "@/lib/console/errors";
import { platformSource } from "@/lib/curriculum/source";
import { languagesOf, pickText } from "@/lib/curriculum/text";
import type { Level, Objective, PlatformVersion, Subject, Topic } from "@/lib/curriculum/types";
import { bySequence, nextSequence, type VersionRules } from "@/lib/curriculum/versions";
import { DeleteContentDialog, LevelDialog, ObjectiveDialog, SubjectDialog, TopicDialog, type DeleteTarget, type TopicPlace } from "./content-dialogs";
import { ObjectiveText, TopicTree } from "./topic-tree";
import { useLevels, useSubjects, useTopics } from "./use-curriculum";

type Dialog =
  | { kind: "level"; level?: Level }
  | { kind: "subject"; subject?: Subject }
  | { kind: "topic"; topic?: Topic; place?: TopicPlace }
  | { kind: "objective"; topicId: string; objective?: Objective; suggested: number }
  | { kind: "delete"; target: DeleteTarget };

/**
 * The content of one version: its levels, its subjects, and the topics and objectives as a tree. A DRAFT can be edited;
 * an ACTIVE or RETIRED version shows the same lists read-only (the page says why). Texts are written per language.
 */
export function ContentEditor({ version, rules }: { version: PlatformVersion; rules: VersionRules }) {
  const t = useTranslations("console.curriculum.content");
  const locale = useLocale();
  const levels = useLevels(platformSource, version.id);
  const subjects = useSubjects(platformSource, version.id);
  const [dialog, setDialog] = useState<Dialog | null>(null);
  const [subjectId, setSubjectId] = useState("");
  const [levelId, setLevelId] = useState("");
  const editable = rules.editContent;
  const scope = { ...(subjectId ? { subjectId } : {}), ...(levelId ? { levelId } : {}) };
  const topicList = useTopics(platformSource, version.id, scope);

  if (levels.isPending || subjects.isPending) return <LoadingRows rows={4} />;
  if (levels.isError || subjects.isError) {
    return <ErrorNotice message={errorMessage(levels.error ?? subjects.error, t("loadFailed"))} onRetry={() => void (levels.isError ? levels.refetch() : subjects.refetch())} />;
  }
  const levelRows = bySequence(levels.data);
  const subjectRows = subjects.data;
  const languages = languagesOf(...levelRows.map((l) => l.name), ...subjectRows.map((s) => s.name));
  if (languages.length === 0) languages.push(locale);
  const subjectName = (id: string) => pickText(subjectRows.find((s) => s.id === id)?.name, locale);
  const levelName = (id: string) => pickText(levelRows.find((l) => l.id === id)?.name, locale);
  const close = () => setDialog(null);
  const placeForNewTopic: TopicPlace | undefined = subjectId && levelId ? { subjectId, levelId } : undefined;

  return (
    <div className="flex flex-col gap-8">
      <section aria-labelledby="cur-levels" className="flex flex-col gap-3">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <h2 id="cur-levels" className="text-lg font-bold">
            {t("levels")}
          </h2>
          {editable ? (
            <Button type="button" variant="outline" size="sm" onClick={() => setDialog({ kind: "level" })} data-testid="curriculum-add-level">
              <PlusIcon aria-hidden />
              {t("level.add")}
            </Button>
          ) : null}
        </div>
        {levelRows.length === 0 ? (
          <EmptyNotice>{t("level.empty")}</EmptyNotice>
        ) : (
          <ul className="flex flex-col gap-1.5" data-testid="curriculum-levels">
            {levelRows.map((level) => (
              <li key={level.id} className="flex flex-wrap items-center gap-3 rounded-2xl border bg-card p-3">
                <span className="min-w-0 flex-1">
                  <span className="me-2 font-mono text-xs font-semibold">{level.code}</span>
                  <span className="font-semibold">{pickText(level.name, locale)}</span>
                  {level.typicalAgeMin !== undefined && level.typicalAgeMax !== undefined ? (
                    <span className="ms-2 text-sm text-muted-foreground">{t("level.ages", { min: level.typicalAgeMin, max: level.typicalAgeMax })}</span>
                  ) : null}
                </span>
                {editable ? <RowActions label={pickText(level.name, locale)} onEdit={() => setDialog({ kind: "level", level })} onDelete={() => setDialog({ kind: "delete", target: { kind: "level", id: level.id } })} /> : null}
              </li>
            ))}
          </ul>
        )}
      </section>

      <section aria-labelledby="cur-subjects" className="flex flex-col gap-3">
        <div className="flex flex-wrap items-center justify-between gap-2">
          <h2 id="cur-subjects" className="text-lg font-bold">
            {t("subjects")}
          </h2>
          {editable ? (
            <Button type="button" variant="outline" size="sm" onClick={() => setDialog({ kind: "subject" })} data-testid="curriculum-add-subject">
              <PlusIcon aria-hidden />
              {t("subject.add")}
            </Button>
          ) : null}
        </div>
        {subjectRows.length === 0 ? (
          <EmptyNotice>{t("subject.empty")}</EmptyNotice>
        ) : (
          <ul className="flex flex-col gap-1.5" data-testid="curriculum-subjects">
            {subjectRows.map((subject) => (
              <li key={subject.id} className="flex flex-wrap items-center gap-3 rounded-2xl border bg-card p-3">
                <span className="min-w-0 flex-1">
                  <span className="me-2 font-mono text-xs font-semibold">{subject.code}</span>
                  <span className="font-semibold">{pickText(subject.name, locale)}</span>
                </span>
                {editable ? <RowActions label={pickText(subject.name, locale)} onEdit={() => setDialog({ kind: "subject", subject })} onDelete={() => setDialog({ kind: "delete", target: { kind: "subject", id: subject.id } })} /> : null}
              </li>
            ))}
          </ul>
        )}
      </section>

      <section aria-labelledby="cur-topics" className="flex flex-col gap-3">
        <h2 id="cur-topics" className="text-lg font-bold">
          {t("topics")}
        </h2>
        <div className="grid gap-3 sm:grid-cols-2">
          <SelectField label={t("filterSubject")} value={subjectId} onChange={setSubjectId} noneLabel={t("all")} options={subjectRows.map((s) => ({ value: s.id, label: pickText(s.name, locale) }))} />
          <SelectField label={t("filterLevel")} value={levelId} onChange={setLevelId} noneLabel={t("all")} options={levelRows.map((l) => ({ value: l.id, label: pickText(l.name, locale) }))} />
        </div>
        {editable ? (
          <div className="flex flex-col items-start gap-1">
            <Button
              type="button"
              variant="outline"
              size="sm"
              disabled={!placeForNewTopic}
              onClick={() => placeForNewTopic && setDialog({ kind: "topic", place: placeForNewTopic })}
              data-testid="curriculum-add-topic"
            >
              <PlusIcon aria-hidden />
              {t("topic.add")}
            </Button>
            {!placeForNewTopic ? <p className="text-sm text-muted-foreground">{t("topic.addHint")}</p> : null}
          </div>
        ) : null}
        <TopicTree
          source={platformSource}
          versionId={version.id}
          scope={scope}
          names={{ subject: subjectName, level: levelName }}
          emptyText={t("topic.empty")}
          topicActions={
            editable
              ? (topic) => (
                  <>
                    <Button type="button" variant="outline" size="sm" onClick={() => setDialog({ kind: "objective", topicId: topic.id, suggested: topic.objectiveCount + 1 })}>
                      <PlusIcon aria-hidden />
                      {t("objective.add")}
                    </Button>
                    <Button type="button" variant="outline" size="sm" onClick={() => setDialog({ kind: "topic", place: { subjectId: topic.subjectId, levelId: topic.levelId, parentTopicId: topic.id } })}>
                      <PlusIcon aria-hidden />
                      {t("topic.addChild")}
                    </Button>
                    <Button type="button" variant="outline" size="sm" onClick={() => setDialog({ kind: "topic", topic })}>
                      <PencilIcon aria-hidden />
                      {t("topic.edit")}
                    </Button>
                    <Button type="button" variant="outline" size="sm" onClick={() => setDialog({ kind: "delete", target: { kind: "topic", id: topic.id } })}>
                      <Trash2Icon aria-hidden />
                      {t("topic.delete")}
                    </Button>
                  </>
                )
              : undefined
          }
          renderObjective={(objective) => (
            <div className="flex flex-wrap items-start gap-2 rounded-xl border p-2.5">
              <ObjectiveText objective={objective} />
              <ObjectiveTypeBadge type={objective.objectiveType} />
              {editable ? (
                <RowActions
                  label={objective.code ?? pickText(objective.description, locale)}
                  onEdit={() => setDialog({ kind: "objective", topicId: objective.topicId, objective, suggested: 1 })}
                  onDelete={() => setDialog({ kind: "delete", target: { kind: "objective", id: objective.id } })}
                />
              ) : null}
            </div>
          )}
        />
      </section>

      {dialog?.kind === "level" ? <LevelDialog versionId={version.id} languages={languages} level={dialog.level} suggestedSequence={nextSequence(levelRows)} onClose={close} /> : null}
      {dialog?.kind === "subject" ? <SubjectDialog versionId={version.id} languages={languages} subject={dialog.subject} onClose={close} /> : null}
      {dialog?.kind === "topic" ? (
        <TopicDialog versionId={version.id} languages={languages} topic={dialog.topic} place={dialog.place} suggestedSequence={dialog.place?.parentTopicId ? 1 : nextSequence(topicList.items)} onClose={close} />
      ) : null}
      {dialog?.kind === "objective" ? (
        <ObjectiveDialog versionId={version.id} languages={languages} topicId={dialog.topicId} objective={dialog.objective} suggestedSequence={dialog.suggested} onClose={close} />
      ) : null}
      {dialog?.kind === "delete" ? <DeleteContentDialog versionId={version.id} target={dialog.target} onClose={close} /> : null}
    </div>
  );
}

function ObjectiveTypeBadge({ type }: { type: string }) {
  const t = useTranslations("console.curriculum.objectiveType");
  const known = type === "OBJECTIVE" || type === "COMPETENCY" || type === "STANDARD";
  return <Badge variant="outline">{known ? t(type) : type}</Badge>;
}

function RowActions({ label, onEdit, onDelete }: { label: string; onEdit: () => void; onDelete: () => void }) {
  const t = useTranslations("console.curriculum.content");
  return (
    <span className="flex gap-1">
      <Button type="button" variant="ghost" size="icon" className="size-11" aria-label={t("editRow", { name: label })} onClick={onEdit}>
        <PencilIcon aria-hidden />
      </Button>
      <Button type="button" variant="ghost" size="icon" className="size-11" aria-label={t("deleteRow", { name: label })} onClick={onDelete}>
        <Trash2Icon aria-hidden />
      </Button>
    </span>
  );
}
