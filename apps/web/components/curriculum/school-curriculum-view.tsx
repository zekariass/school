"use client";

import { useQueries, useQueryClient } from "@tanstack/react-query";
import { BookOpenCheckIcon, CircleOffIcon, LinkIcon, PlusIcon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useState } from "react";
import { useFormatDate } from "@/components/calendar-preference";
import { FormField } from "@/components/console/form-field";
import { EmptyNotice, ErrorNotice, LoadingRows } from "@/components/console/states";
import { SelectField } from "@/components/school/fields";
import { FormDialog } from "@/components/school/form-dialog";
import { PageHeader, pageContainerClass } from "@/components/school/page-header";
import { RequirePermission } from "@/components/school/require-permission";
import { useSchool } from "@/components/school/school-context";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Input } from "@/components/ui/input";
import { ApiRequestError } from "@/lib/api-error";
import { errorMessage } from "@/lib/console/errors";
import { adoptVersion, ck, CURRICULUM_GC_MS, endAdoption, fetchSchoolLevels, fetchSchoolSubjects, mapGradeLevel, mapSubject, setSchoolSystem } from "@/lib/curriculum/queries";
import { adoptableVersions, currentAdoptions, levelOptions, mappingProgress, pastAdoptions, staleMapping, subjectOptions } from "@/lib/curriculum/school";
import { pickText } from "@/lib/curriculum/text";
import type { Adoption, SchoolVersion } from "@/lib/curriculum/types";
import { isIsoDate } from "@/lib/curriculum/versions";
import { SP } from "@/lib/school/access";
import { useAdoptions, useCurriculumCapabilities, useMappings, useSchoolVersions, useSystemChoices } from "./use-curriculum";
import { useCurriculumSubmit } from "./use-submit";

const isFeatureOff = (error: unknown) => error instanceof ApiRequestError && error.problem?.code === "curriculum.feature_disabled";

/**
 * A school's curriculum settings: the education system it follows, the versions it has adopted (and when) and how its
 * grades and subjects map to a version's levels and subjects. Changes need `school.curriculum.manage`; the API decides
 * again and refuses a version the school may not use. Without a mapped subject nobody can record mastery for it.
 */
export function SchoolCurriculumView() {
  const t = useTranslations("school.curriculum");
  const { school } = useSchool();
  const caps = useCurriculumCapabilities(school.id);

  return (
    <RequirePermission anyOf={[SP.curriculumManage]}>
      <div className={pageContainerClass("narrow")} data-testid="school-curriculum">
        <PageHeader icon={BookOpenCheckIcon} title={t("title")} description={t("subtitle")} />
        {caps.isPending ? (
          <LoadingRows rows={4} />
        ) : caps.isError ? (
          isFeatureOff(caps.error) ? (
            <EmptyNotice icon={CircleOffIcon}>{t("off")}</EmptyNotice>
          ) : (
            <ErrorNotice message={errorMessage(caps.error, t("loadFailed"))} onRetry={() => void caps.refetch()} />
          )
        ) : !caps.data.enabled ? (
          <EmptyNotice icon={CircleOffIcon}>{t("off")}</EmptyNotice>
        ) : (
          <Sections schoolId={school.id} />
        )}
      </div>
    </RequirePermission>
  );
}

function Sections({ schoolId }: { schoolId: string }) {
  return (
    <>
      <SystemCard schoolId={schoolId} />
      <AdoptionsCard schoolId={schoolId} />
      <MappingCard schoolId={schoolId} />
    </>
  );
}

// --- the education system -----------------------------------------------------------------------------------------------

function SystemCard({ schoolId }: { schoolId: string }) {
  const t = useTranslations("school.curriculum.system");
  const choices = useSystemChoices(schoolId);
  const [picked, setPicked] = useState<string | null>(null);
  const current = choices.data?.find((c) => c.selected)?.id ?? "";
  const value = picked ?? current;
  const save = useCurriculumSubmit({
    mutationFn: async () => setSchoolSystem(schoolId, value || undefined),
    invalidate: [ck.systemChoices(schoolId), ck.schoolVersions(schoolId)],
    successMessage: t("saved"),
    onSuccess: () => setPicked(null),
  });
  return (
    <Card>
      <CardHeader>
        <CardTitle className="text-lg">{t("title")}</CardTitle>
        <CardDescription>{t("help")}</CardDescription>
      </CardHeader>
      <CardContent className="flex flex-col gap-3">
        {choices.isPending ? <LoadingRows rows={1} /> : null}
        {choices.isError ? <ErrorNotice message={errorMessage(choices.error, t("loadFailed"))} onRetry={() => void choices.refetch()} /> : null}
        {choices.isSuccess ? (
          <>
            <SelectField
              label={t("label")}
              value={value}
              onChange={setPicked}
              noneLabel={t("none")}
              hint={t("noneHint")}
              options={choices.data.map((c) => ({ value: c.id, label: c.countryCode ? `${c.name} (${c.countryCode})` : c.name }))}
            />
            {save.isError ? (
              <p role="alert" className="text-sm font-medium text-destructive">
                {errorMessage(save.error, t("failed"))}
              </p>
            ) : null}
            {value !== current ? (
              <div className="flex gap-2">
                <Button type="button" onClick={() => save.mutate()} disabled={save.isPending} data-testid="curriculum-system-save">
                  {save.isPending ? t("saving") : t("save")}
                </Button>
                <Button type="button" variant="outline" onClick={() => setPicked(null)} disabled={save.isPending}>
                  {t("cancel")}
                </Button>
              </div>
            ) : null}
          </>
        ) : null}
      </CardContent>
    </Card>
  );
}

// --- adoption -----------------------------------------------------------------------------------------------------------

function AdoptionsCard({ schoolId }: { schoolId: string }) {
  const t = useTranslations("school.curriculum.adoption");
  const formatDate = useFormatDate();
  const adoptions = useAdoptions(schoolId);
  const versions = useSchoolVersions(schoolId);
  const [dialog, setDialog] = useState<{ kind: "adopt" } | { kind: "end"; adoption: Adoption } | null>(null);
  const close = () => setDialog(null);
  const current = adoptions.data ? currentAdoptions(adoptions.data) : [];
  const past = adoptions.data ? pastAdoptions(adoptions.data) : [];
  const available = versions.data && adoptions.data ? adoptableVersions(versions.data, adoptions.data) : [];

  return (
    <Card>
      <CardHeader>
        <CardTitle className="text-lg">{t("title")}</CardTitle>
        <CardDescription>{t("help")}</CardDescription>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        {adoptions.isPending ? <LoadingRows rows={2} /> : null}
        {adoptions.isError ? <ErrorNotice message={errorMessage(adoptions.error, t("loadFailed"))} onRetry={() => void adoptions.refetch()} /> : null}
        {adoptions.isSuccess ? (
          <>
            {current.length === 0 ? <EmptyNotice icon={LinkIcon}>{t("noneCurrent")}</EmptyNotice> : null}
            <ul className="flex flex-col gap-2" data-testid="curriculum-adoptions">
              {current.map((a) => (
                <li key={a.id} className="flex flex-wrap items-center gap-3 rounded-2xl border bg-card p-3" data-testid="curriculum-adoption">
                  <span className="min-w-0 flex-1">
                    <span className="block font-semibold">{a.version.name}</span>
                    <span className="mt-1 flex flex-wrap items-center gap-2 text-sm text-muted-foreground">
                      <span>{a.version.educationSystem.name}</span>
                      <span className="font-mono text-xs">{a.version.versionLabel}</span>
                      <span>{t("since", { date: formatDate(a.adoptedFrom) })}</span>
                      {a.adoptedTo ? <span>{t("until", { date: formatDate(a.adoptedTo) })}</span> : null}
                    </span>
                  </span>
                  <Button type="button" variant="outline" onClick={() => setDialog({ kind: "end", adoption: a })}>
                    {t("end")}
                  </Button>
                </li>
              ))}
            </ul>
            <div>
              <Button type="button" onClick={() => setDialog({ kind: "adopt" })} disabled={available.length === 0} data-testid="curriculum-adopt">
                <PlusIcon aria-hidden />
                {t("adopt")}
              </Button>
              {versions.isSuccess && available.length === 0 ? <p className="mt-2 text-sm text-muted-foreground">{t("nothingToAdopt")}</p> : null}
            </div>
            {past.length > 0 ? (
              <div className="flex flex-col gap-1.5">
                <h3 className="text-sm font-bold text-muted-foreground">{t("history")}</h3>
                <ul className="flex flex-col gap-1.5">
                  {past.map((a) => (
                    <li key={a.id} className="flex flex-wrap items-center gap-2 rounded-xl border px-3 py-2 text-sm">
                      <span className="font-medium">{a.version.name}</span>
                      <span className="font-mono text-xs text-muted-foreground">{a.version.versionLabel}</span>
                      <span className="text-muted-foreground">{a.adoptedTo ? t("range", { from: formatDate(a.adoptedFrom), to: formatDate(a.adoptedTo) }) : t("since", { date: formatDate(a.adoptedFrom) })}</span>
                    </li>
                  ))}
                </ul>
              </div>
            ) : null}
          </>
        ) : null}
      </CardContent>
      {dialog?.kind === "adopt" ? <AdoptDialog schoolId={schoolId} versions={available} onClose={close} /> : null}
      {dialog?.kind === "end" ? <EndDialog schoolId={schoolId} adoption={dialog.adoption} onClose={close} /> : null}
    </Card>
  );
}

function AdoptDialog({ schoolId, versions, onClose }: { schoolId: string; versions: readonly SchoolVersion[]; onClose: () => void }) {
  const t = useTranslations("school.curriculum.adoption");
  const [versionId, setVersionId] = useState(versions.length === 1 ? versions[0]!.id : "");
  const [from, setFrom] = useState("");
  const [show, setShow] = useState(false);
  const fromProblem = from && !isIsoDate(from) ? t("dateInvalid") : null;
  const save = useCurriculumSubmit({
    mutationFn: async (_: void, key) => adoptVersion(schoolId, versionId, from || undefined, key),
    invalidate: [ck.adoptions(schoolId), ck.mappings(schoolId), ck.schoolVersions(schoolId)],
    successMessage: t("adopted"),
    onSuccess: onClose,
  });
  return (
    <FormDialog
      icon={LinkIcon}
      title={t("adoptTitle")}
      description={t("adoptHelp")}
      submitLabel={t("adopt")}
      pending={save.isPending}
      error={save.isError ? errorMessage(save.error, t("failed")) : null}
      onClose={onClose}
      onSubmit={() => {
        setShow(true);
        if (!versionId || fromProblem) return;
        save.mutate();
      }}
    >
      <SelectField
        label={t("version")}
        value={versionId}
        onChange={setVersionId}
        placeholder={t("chooseVersion")}
        error={show && !versionId ? t("versionRequired") : null}
        options={versions.map((v) => ({ value: v.id, label: `${v.educationSystem.name}: ${v.name} (${v.versionLabel})` }))}
      />
      <FormField label={t("from")} hint={t("fromHint")} error={fromProblem}>
        {(props) => <Input {...props} type="date" value={from} onChange={(e) => setFrom(e.target.value)} />}
      </FormField>
    </FormDialog>
  );
}

function EndDialog({ schoolId, adoption, onClose }: { schoolId: string; adoption: Adoption; onClose: () => void }) {
  const t = useTranslations("school.curriculum.adoption");
  const [to, setTo] = useState("");
  const toProblem = to && (!isIsoDate(to) || to < adoption.adoptedFrom) ? t("dateInvalid") : null;
  const save = useCurriculumSubmit({
    mutationFn: async () => endAdoption(schoolId, adoption.id, to || undefined),
    invalidate: [ck.adoptions(schoolId), ck.mappings(schoolId), ck.schoolVersions(schoolId)],
    successMessage: t("ended"),
    onSuccess: onClose,
  });
  return (
    <FormDialog
      icon={LinkIcon}
      title={t("endTitle", { label: adoption.version.versionLabel })}
      description={t("endHelp")}
      submitLabel={t("endConfirm")}
      pending={save.isPending}
      error={save.isError ? errorMessage(save.error, t("failed")) : null}
      onClose={onClose}
      onSubmit={() => {
        if (toProblem) return;
        save.mutate();
      }}
    >
      <FormField label={t("to")} hint={t("toHint")} error={toProblem}>
        {(props) => <Input {...props} type="date" value={to} min={adoption.adoptedFrom} onChange={(e) => setTo(e.target.value)} />}
      </FormField>
    </FormDialog>
  );
}

// --- mapping ------------------------------------------------------------------------------------------------------------

function MappingCard({ schoolId }: { schoolId: string }) {
  const t = useTranslations("school.curriculum.mapping");
  const locale = useLocale();
  const queryClient = useQueryClient();
  const mappings = useMappings(schoolId);
  const adoptions = useAdoptions(schoolId);
  const followed = (adoptions.data ? currentAdoptions(adoptions.data) : []).map((a) => ({ id: a.version.id, versionLabel: a.version.versionLabel }));
  const levels = useQueries({
    queries: followed.map((v) => ({ queryKey: ck.schoolLevels(schoolId, v.id), queryFn: () => fetchSchoolLevels(schoolId, v.id), gcTime: CURRICULUM_GC_MS, retry: false })),
  });
  const subjects = useQueries({
    queries: followed.map((v) => ({ queryKey: ck.schoolSubjects(schoolId, v.id), queryFn: () => fetchSchoolSubjects(schoolId, v.id), gcTime: CURRICULUM_GC_MS, retry: false })),
  });

  const loading = mappings.isPending || adoptions.isPending || levels.some((q) => q.isPending) || subjects.some((q) => q.isPending);
  const failed = [mappings, adoptions, ...levels, ...subjects].find((q) => q.isError);
  const levelChoices = levelOptions(followed, (id) => levels[followed.findIndex((v) => v.id === id)]?.data, locale);
  const subjectChoices = subjectOptions(followed, (id) => subjects[followed.findIndex((v) => v.id === id)]?.data, locale);
  const progress = mappings.data ? mappingProgress(mappings.data.gradeLevels, mappings.data.subjects) : null;

  const refresh = () => queryClient.invalidateQueries({ queryKey: ck.mappings(schoolId) });

  return (
    <Card>
      <CardHeader>
        <CardTitle className="text-lg">{t("title")}</CardTitle>
        <CardDescription>{t("help")}</CardDescription>
      </CardHeader>
      <CardContent className="flex flex-col gap-6">
        {loading ? <LoadingRows rows={3} /> : null}
        {failed ? <ErrorNotice message={errorMessage(failed.error, t("loadFailed"))} onRetry={() => void failed.refetch()} /> : null}
        {!loading && !failed && mappings.data ? (
          followed.length === 0 ? (
            <EmptyNotice icon={LinkIcon}>{t("adoptFirst")}</EmptyNotice>
          ) : (
            <>
              <section aria-labelledby="cur-map-grades" className="flex flex-col gap-2">
                <h3 id="cur-map-grades" className="font-bold">
                  {t("grades")}
                  {progress ? <span className="ms-2 text-sm font-normal text-muted-foreground">{t("progress", { mapped: progress.grades.mapped, total: progress.grades.total })}</span> : null}
                </h3>
                {mappings.data.gradeLevels.length === 0 ? <p className="text-sm text-muted-foreground">{t("noGrades")}</p> : null}
                <ul className="flex flex-col gap-2" data-testid="curriculum-grade-mappings">
                  {mappings.data.gradeLevels.map((grade) => (
                    <MappingRow
                      key={grade.id}
                      label={grade.name}
                      value={grade.academicLevelId ?? ""}
                      options={levelChoices}
                      staleLabel={staleMapping(grade.versionId, followed) && grade.academicLevelId ? pickText(grade.levelName, locale) || (grade.levelCode ?? "") : null}
                      save={(id) => mapGradeLevel(schoolId, grade.id, id)}
                      onSaved={refresh}
                    />
                  ))}
                </ul>
              </section>
              <section aria-labelledby="cur-map-subjects" className="flex flex-col gap-2">
                <h3 id="cur-map-subjects" className="font-bold">
                  {t("subjects")}
                  {progress ? <span className="ms-2 text-sm font-normal text-muted-foreground">{t("progress", { mapped: progress.subjects.mapped, total: progress.subjects.total })}</span> : null}
                </h3>
                <p className="text-sm text-muted-foreground">{t("subjectsHelp")}</p>
                {mappings.data.subjects.length === 0 ? <p className="text-sm text-muted-foreground">{t("noSubjects")}</p> : null}
                <ul className="flex flex-col gap-2" data-testid="curriculum-subject-mappings">
                  {mappings.data.subjects.map((subject) => (
                    <MappingRow
                      key={subject.id}
                      label={subject.name}
                      value={subject.curriculumSubjectId ?? ""}
                      options={subjectChoices}
                      staleLabel={staleMapping(subject.versionId, followed) && subject.curriculumSubjectId ? pickText(subject.curriculumSubjectName, locale) || (subject.curriculumSubjectCode ?? "") : null}
                      save={(id) => mapSubject(schoolId, subject.id, id)}
                      onSaved={refresh}
                    />
                  ))}
                </ul>
              </section>
            </>
          )
        ) : null}
      </CardContent>
    </Card>
  );
}

/** One grade or subject with a select: a choice is saved at once (and the API's refusal is shown beside the row). */
function MappingRow({
  label,
  value,
  options,
  staleLabel,
  save,
  onSaved,
}: {
  label: string;
  value: string;
  options: readonly { value: string; label: string }[];
  /** The name of a mapping to a version the school no longer follows (kept as history until changed). */
  staleLabel: string | null;
  save: (id: string | undefined) => Promise<unknown>;
  onSaved: () => void;
}) {
  const t = useTranslations("school.curriculum.mapping");
  const [saved, setSaved] = useState(false);
  const mutation = useCurriculumSubmit({
    mutationFn: async (id: string) => save(id || undefined),
    onSuccess: () => {
      setSaved(true);
      onSaved();
    },
  });
  const all = staleLabel && value && !options.some((o) => o.value === value) ? [{ value, label: t("stale", { name: staleLabel }) }, ...options] : options;
  return (
    <li className="flex flex-col gap-1 rounded-2xl border bg-card p-3" data-testid="curriculum-mapping-row">
      <SelectField
        label={label}
        value={value}
        onChange={(id) => {
          setSaved(false);
          mutation.mutate(id);
        }}
        noneLabel={t("notMapped")}
        options={all}
        disabled={mutation.isPending}
      />
      {mutation.isError ? (
        <p role="alert" className="text-sm font-medium text-destructive">
          {errorMessage(mutation.error, t("failed"))}
        </p>
      ) : saved ? (
        <p role="status" className="text-sm text-muted-foreground">
          {t("saved")}
        </p>
      ) : null}
      {staleLabel ? <Badge variant="outline" className="self-start">{t("staleBadge")}</Badge> : null}
    </li>
  );
}
