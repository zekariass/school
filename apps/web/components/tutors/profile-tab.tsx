"use client";

import { useQuery } from "@tanstack/react-query";
import { XIcon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useState } from "react";
import { FormField } from "@/components/console/form-field";
import { ImageUploader } from "@/components/media/image-uploader";
import { MediaImage } from "@/components/media/media-image";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Input } from "@/components/ui/input";
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select";
import { Textarea } from "@/components/ui/textarea";
import { languageLabel } from "@school/i18n/locales";
import { fieldErrors } from "@/lib/console/errors";
import { TUTOR_GC_MS, fetchLanguages, replaceLanguages, replaceSubjects, tk, updateProfile } from "@/lib/tutors/queries";
import { LIMITS, PROFICIENCIES, type Proficiency, type TutorProfile } from "@/lib/tutors/types";
import {
  addLanguage,
  addSubject,
  draftOf,
  isEmptyPatch,
  profilePatch,
  profileProblems,
  removeLanguage,
  removeSubject,
  type ListProblem,
} from "@/lib/tutors/view";
import { InlineProblem, SavedNote, useApplyProfile, useTutorMutation } from "./shared";

/** The text, photo, subjects and languages of a tutor. Each card saves on its own and shows what the API answered. */
export function ProfileTab({ profile }: { profile: TutorProfile }) {
  return (
    <div className="flex flex-col gap-6">
      <DetailsCard profile={profile} />
      <PhotoCard profile={profile} />
      <SubjectsCard profile={profile} />
      <LanguagesCard profile={profile} />
    </div>
  );
}

function DetailsCard({ profile }: { profile: TutorProfile }) {
  const t = useTranslations("tutors");
  const apply = useApplyProfile();
  const saved = draftOf(profile);
  const [draft, setDraft] = useState(saved);
  const problems = profileProblems(draft);
  const patch = profilePatch(draft, saved);
  const save = useTutorMutation(async () => updateProfile(patch), async (next) => {
    await apply(next);
    setDraft(draftOf(next));
  });
  const server = save.isError ? fieldErrors(save.error) : {};

  return (
    <Card>
      <CardHeader>
        <CardTitle>{t("details.title")}</CardTitle>
        <CardDescription>{t("details.hint")}</CardDescription>
      </CardHeader>
      <CardContent>
        <form
          noValidate
          className="flex flex-col gap-4"
          onSubmit={(event) => {
            event.preventDefault();
            if (Object.keys(problems).length === 0 && !isEmptyPatch(patch)) save.mutate();
          }}
        >
          <FormField
            label={t("details.headline")}
            hint={t("details.headlineHint", { count: draft.headline.trim().length, max: LIMITS.headline })}
            error={problems.headline ? t(`profileProblem.${problems.headline}`) : (server.headline ?? null)}
          >
            {(props) => <Input {...props} value={draft.headline} onChange={(e) => setDraft({ ...draft, headline: e.target.value })} />}
          </FormField>
          <FormField
            label={t("details.bio")}
            hint={t("details.bioHint", { count: draft.bio.trim().length, max: LIMITS.bio })}
            error={problems.bio ? t(`profileProblem.${problems.bio}`) : (server.bio ?? null)}
          >
            {(props) => <Textarea {...props} rows={6} value={draft.bio} onChange={(e) => setDraft({ ...draft, bio: e.target.value })} />}
          </FormField>
          <FormField label={t("details.years")} hint={t("details.yearsHint")} error={problems.years ? t(`profileProblem.${problems.years}`) : (server.yearsExperience ?? null)}>
            {(props) => <Input {...props} inputMode="numeric" className="max-w-40" value={draft.years} onChange={(e) => setDraft({ ...draft, years: e.target.value })} />}
          </FormField>
          <p className="text-sm text-muted-foreground">{t("details.changeNote")}</p>
          {save.isError ? <InlineProblem error={save.error} fallback={t("saveFailed")} /> : null}
          <div className="flex flex-wrap items-center gap-3">
            <Button type="submit" disabled={save.isPending || isEmptyPatch(patch) || Object.keys(problems).length > 0}>
              {t("details.save")}
            </Button>
            <SavedNote show={save.isSuccess && isEmptyPatch(patch)} />
          </div>
        </form>
      </CardContent>
    </Card>
  );
}

/** The listing photo: an AVATAR upload of the tutor's own account, attached with PATCH /tutors/me. */
function PhotoCard({ profile }: { profile: TutorProfile }) {
  const t = useTranslations("tutors.photo");
  const apply = useApplyProfile();
  const attach = useTutorMutation(async (mediaId: string) => updateProfile({ photoMediaId: mediaId }), apply);
  const clear = useTutorMutation(async () => updateProfile({ clearPhoto: true }), apply);

  return (
    <Card>
      <CardHeader>
        <CardTitle>{t("title")}</CardTitle>
        <CardDescription>{t("hint")}</CardDescription>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        {profile.photoMediaId ? (
          <span className="grid size-32 place-items-center overflow-hidden rounded-2xl bg-muted">
            <MediaImage mediaId={profile.photoMediaId} variant="SMALL" alt={t("alt")} width={128} height={128} className="size-full object-cover" />
          </span>
        ) : null}
        <ImageUploader
          purpose="AVATAR"
          hasImage={!!profile.photoMediaId}
          labels={{ choose: t("choose"), change: t("change"), remove: t("remove") }}
          onUploaded={async (mediaId) => {
            await attach.mutateAsync(mediaId);
          }}
          onRemove={async () => {
            await clear.mutateAsync();
          }}
        />
      </CardContent>
    </Card>
  );
}

function listProblemText(t: ReturnType<typeof useTranslations>, problem: ListProblem) {
  return t(`listProblem.${problem}`);
}

function SubjectsCard({ profile }: { profile: TutorProfile }) {
  const t = useTranslations("tutors");
  const apply = useApplyProfile();
  const saved = (profile.subjects ?? []).map((s) => s.subjectName ?? "").filter(Boolean);
  const [list, setList] = useState<string[]>(saved);
  const [text, setText] = useState("");
  const [problem, setProblem] = useState<ListProblem | null>(null);
  const changed = list.join("\n") !== saved.join("\n");
  const save = useTutorMutation(async () => replaceSubjects(list), async (next) => {
    await apply(next);
    setList((next.subjects ?? []).map((s) => s.subjectName ?? "").filter(Boolean));
  });

  function add() {
    const result = addSubject(list, text);
    setProblem(result.problem ?? null);
    if (!result.problem) {
      setList(result.list);
      setText("");
    }
  }

  return (
    <Card>
      <CardHeader>
        <CardTitle>{t("subjects.title")}</CardTitle>
        <CardDescription>{t("subjects.hint", { max: LIMITS.subjects })}</CardDescription>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        {list.length === 0 ? (
          <p className="text-sm text-muted-foreground">{t("subjects.empty")}</p>
        ) : (
          <ul className="flex flex-wrap gap-2" data-testid="tutor-subjects">
            {list.map((name) => (
              <li key={name} className="flex items-center gap-1 rounded-full bg-secondary ps-3 text-sm font-medium text-secondary-foreground">
                {name}
                <Button type="button" variant="ghost" size="icon" className="size-8 rounded-full" aria-label={t("subjects.remove", { name })} onClick={() => setList(removeSubject(list, name))}>
                  <XIcon className="size-4" aria-hidden />
                </Button>
              </li>
            ))}
          </ul>
        )}
        <form
          noValidate
          className="flex flex-wrap items-start gap-2"
          onSubmit={(event) => {
            event.preventDefault();
            add();
          }}
        >
          <FormField label={t("subjects.add")} error={problem ? listProblemText(t, problem) : null} className="min-w-56 flex-1">
            {(props) => <Input {...props} value={text} onChange={(e) => setText(e.target.value)} />}
          </FormField>
          <Button type="submit" variant="outline" className="mt-[1.625rem]">
            {t("subjects.addButton")}
          </Button>
        </form>
        {save.isError ? <InlineProblem error={save.error} fallback={t("saveFailed")} /> : null}
        <div className="flex flex-wrap items-center gap-3">
          <Button type="button" disabled={!changed || save.isPending} onClick={() => save.mutate()}>
            {t("subjects.save")}
          </Button>
          <SavedNote show={save.isSuccess && !changed} />
        </div>
      </CardContent>
    </Card>
  );
}

function LanguagesCard({ profile }: { profile: TutorProfile }) {
  const t = useTranslations("tutors");
  const locale = useLocale();
  const apply = useApplyProfile();
  const languages = useQuery({
    queryKey: tk.languages,
    queryFn: fetchLanguages,
    staleTime: 10 * 60_000,
    gcTime: TUTOR_GC_MS,
  });
  const saved = (profile.languages ?? []).map((l) => ({ languageCode: l.languageCode ?? "", proficiency: l.proficiency ?? "FLUENT" }));
  const [list, setList] = useState(saved);
  const [code, setCode] = useState("");
  const [level, setLevel] = useState<Proficiency>("FLUENT");
  const [problem, setProblem] = useState<ListProblem | null>(null);
  const key = (items: typeof list) => items.map((l) => `${l.languageCode}:${l.proficiency}`).join("|");
  const changed = key(list) !== key(saved);
  const save = useTutorMutation(async () => replaceLanguages(list), async (next) => {
    await apply(next);
    setList((next.languages ?? []).map((l) => ({ languageCode: l.languageCode ?? "", proficiency: l.proficiency ?? "FLUENT" })));
  });

  function add() {
    const result = addLanguage(list, code, level);
    setProblem(result.problem ?? null);
    if (!result.problem) {
      setList(result.list);
      setCode("");
    }
  }

  return (
    <Card>
      <CardHeader>
        <CardTitle>{t("languages.title")}</CardTitle>
        <CardDescription>{t("languages.hint", { max: LIMITS.languages })}</CardDescription>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        {list.length === 0 ? (
          <p className="text-sm text-muted-foreground">{t("languages.empty")}</p>
        ) : (
          <ul className="flex flex-wrap gap-2" data-testid="tutor-languages">
            {list.map((l) => {
              const name = languageLabel(l.languageCode, locale);
              return (
                <li key={l.languageCode} className="flex items-center gap-1 rounded-full bg-secondary ps-3 text-sm font-medium text-secondary-foreground">
                  {name} · {t(`proficiency.${l.proficiency}`)}
                  <Button type="button" variant="ghost" size="icon" className="size-8 rounded-full" aria-label={t("languages.remove", { name })} onClick={() => setList(removeLanguage(list, l.languageCode))}>
                    <XIcon className="size-4" aria-hidden />
                  </Button>
                </li>
              );
            })}
          </ul>
        )}
        <div className="flex flex-wrap items-start gap-2">
          <FormField label={t("languages.language")} error={problem ? listProblemText(t, problem) : null} className="min-w-48 flex-1">
            {(props) => (
              <Select value={code} onValueChange={setCode}>
                <SelectTrigger {...props} className="w-full">
                  <SelectValue placeholder={t("languages.choose")} />
                </SelectTrigger>
                <SelectContent>
                  {(languages.data ?? []).map((language) => (
                    <SelectItem key={language.code} value={language.code}>
                      {languageLabel(language.code, locale)}
                    </SelectItem>
                  ))}
                </SelectContent>
              </Select>
            )}
          </FormField>
          <FormField label={t("languages.level")} className="min-w-44">
            {(props) => (
              <Select value={level} onValueChange={(value) => setLevel(value as Proficiency)}>
                <SelectTrigger {...props} className="w-full">
                  <SelectValue />
                </SelectTrigger>
                <SelectContent>
                  {PROFICIENCIES.map((p) => (
                    <SelectItem key={p} value={p}>
                      {t(`proficiency.${p}`)}
                    </SelectItem>
                  ))}
                </SelectContent>
              </Select>
            )}
          </FormField>
          <Button type="button" variant="outline" className="mt-[1.625rem]" onClick={add}>
            {t("languages.addButton")}
          </Button>
        </div>
        {save.isError ? <InlineProblem error={save.error} fallback={t("saveFailed")} /> : null}
        <div className="flex flex-wrap items-center gap-3">
          <Button type="button" disabled={!changed || save.isPending} onClick={() => save.mutate()}>
            {t("languages.save")}
          </Button>
          <SavedNote show={save.isSuccess && !changed} />
        </div>
      </CardContent>
    </Card>
  );
}
