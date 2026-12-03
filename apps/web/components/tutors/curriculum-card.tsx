"use client";

import { useQuery } from "@tanstack/react-query";
import { useLocale, useTranslations } from "next-intl";
import { useState } from "react";
import { FormField } from "@/components/console/form-field";
import { ErrorNotice, LoadingRows } from "@/components/console/states";
import { ChoiceSelect } from "@/components/tutor-directory/choice-select";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { errorMessage } from "@/lib/console/errors";
import { DIRECTORY_GC_MS, REFERENCE_STALE_MS, dk, fetchCurriculum } from "@/lib/tutor-directory/queries";
import type { CurriculumOptions } from "@/lib/tutor-directory/types";
import { levelsOf, localName } from "@/lib/tutor-directory/view";
import { updateSubjectDetails } from "@/lib/tutors/queries";
import { linkDraft, linkRequests, sameLink, type LinkDraft } from "@/lib/tutors/teaching";
import type { TutorProfile, TutorSubject } from "@/lib/tutors/types";
import { InlineProblem, SavedNote, useApplyProfile, useTutorMutation } from "./shared";

/**
 * The optional link of each listed subject to the national curriculum offered in the tutor's country
 * (`GET /tutor-directory/curriculum`): the subject and a range of levels. A choice that is no longer offered stays
 * until the tutor changes it.
 */
export function CurriculumCard({ profile }: { profile: TutorProfile }) {
  const t = useTranslations("tutors.teaching.curriculum");
  const curriculum = useQuery({ queryKey: dk.curriculum, queryFn: fetchCurriculum, gcTime: DIRECTORY_GC_MS, staleTime: REFERENCE_STALE_MS, retry: false });
  const subjects = profile.subjects ?? [];
  const linked = subjects.some((s) => s.curriculumSubjectId || s.levelFromId);
  const none = !!curriculum.data && (curriculum.data.subjects ?? []).length === 0;

  return (
    <Card>
      <CardHeader>
        <CardTitle>{t("title")}</CardTitle>
        <CardDescription>{t("hint")}</CardDescription>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        {subjects.length === 0 ? <p className="text-sm text-muted-foreground">{t("noSubjects")}</p> : null}
        {curriculum.isError ? <ErrorNotice message={errorMessage(curriculum.error, t("loadFailed"))} onRetry={() => void curriculum.refetch()} /> : null}
        {!curriculum.data && !curriculum.isError && subjects.length > 0 ? <LoadingRows rows={2} /> : null}
        {none ? <p className="text-sm text-muted-foreground">{t("none")}</p> : null}
        {curriculum.data && (!none || linked)
          ? subjects.map((subject) => <SubjectLink key={subject.id} subject={subject} curriculum={curriculum.data} />)
          : null}
      </CardContent>
    </Card>
  );
}

function SubjectLink({ subject, curriculum }: { subject: TutorSubject; curriculum: CurriculumOptions }) {
  const t = useTranslations("tutors.teaching.curriculum");
  const tutors = useTranslations("tutors");
  const locale = useLocale();
  const apply = useApplyProfile();
  const saved = linkDraft(subject);
  const [draft, setDraft] = useState<LinkDraft>(saved);

  const subjects = (curriculum.subjects ?? []).flatMap((s) => (s.id ? [{ value: s.id, label: localName(s.name, locale) || s.code || s.id, versionId: s.versionId }] : []));
  const levels = curriculum.levels ?? [];
  const version = subjects.find((s) => s.value === draft.subject)?.versionId ?? levels.find((l) => l.id === draft.from)?.versionId;
  const inVersion = version ? levelsOf(levels, version) : [];
  const fromSequence = inVersion.find((l) => l.id === draft.from)?.sequence;
  const option = (l: (typeof inVersion)[number]) => (l.id ? [{ value: l.id, label: localName(l.name, locale) || l.code || l.id }] : []);
  const fromOptions = withCurrent(inVersion.flatMap(option), draft.from, t("retired"));
  const toOptions = withCurrent(
    inVersion.filter((l) => fromSequence === undefined || (l.sequence ?? 0) >= fromSequence).flatMap(option),
    draft.to,
    t("retired"),
  );
  const offered = (id: string) => subjects.some((s) => s.value === id) || levels.some((l) => l.id === id);
  const requests = linkRequests(draft, saved, offered);
  const changed = !sameLink(draft, saved);

  const save = useTutorMutation(
    async () => {
      let profile;
      try {
        for (const body of requests ?? []) profile = await updateSubjectDetails(subject.id ?? "", body);
      } catch (error) {
        // The first of two requests may have been applied (the link cleared): show what the API holds now.
        if (profile) await apply(profile);
        throw error;
      }
      return profile;
    },
    async (next) => {
      if (!next) return;
      await apply(next);
      const row = (next.subjects ?? []).find((s) => s.id === subject.id);
      if (row) setDraft(linkDraft(row));
    },
  );

  return (
    <fieldset className="flex flex-col gap-3 rounded-2xl border p-3" data-testid="tutor-subject-link">
      <legend className="px-1 font-semibold">{subject.subjectName}</legend>
      <div className="grid gap-3 sm:grid-cols-3">
        <FormField label={t("subject")}>
          {(props) => (
            <ChoiceSelect
              {...props}
              value={draft.subject}
              noneLabel={t("noLink")}
              options={withCurrent(subjects, draft.subject, t("retired"))}
              // Another subject may belong to another curriculum version: its levels are chosen again.
              onChange={(value) => setDraft(value === saved.subject ? saved : { subject: value, from: "", to: "" })}
            />
          )}
        </FormField>
        {draft.subject ? (
          <>
            <FormField label={t("from")}>
              {(props) => (
                <ChoiceSelect {...props} value={draft.from} noneLabel={t("noLevel")} options={fromOptions} onChange={(from) => setDraft({ ...draft, from, to: "" })} />
              )}
            </FormField>
            {draft.from ? (
              <FormField label={t("to")}>
                {(props) => <ChoiceSelect {...props} value={draft.to} noneLabel={t("noLevel")} options={toOptions} onChange={(to) => setDraft({ ...draft, to })} />}
              </FormField>
            ) : null}
          </>
        ) : null}
      </div>
      {requests === null ? (
        <p role="alert" className="text-sm font-medium text-destructive">
          {t("retiredChange")}
        </p>
      ) : null}
      {save.isError ? <InlineProblem error={save.error} fallback={tutors("saveFailed")} /> : null}
      <div className="flex flex-wrap items-center gap-3">
        <Button type="button" variant="outline" disabled={!changed || requests === null || save.isPending} onClick={() => save.mutate()}>
          {t("save", { name: subject.subjectName ?? "" })}
        </Button>
        <SavedNote show={save.isSuccess && !changed} />
      </div>
    </fieldset>
  );
}

/** A saved choice that is no longer offered stays selectable under a neutral name (the API sends only its id here). */
function withCurrent(options: { value: string; label: string }[], current: string, label: string) {
  return !current || options.some((o) => o.value === current) ? options : [...options, { value: current, label }];
}
