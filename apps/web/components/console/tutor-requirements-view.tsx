"use client";

import { useQuery, useQueryClient } from "@tanstack/react-query";
import { ArrowDownIcon, ArrowUpIcon, BabyIcon, FileTextIcon, InfoIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { NothingHere } from "@/components/moderation/nothing-here";
import { PageHeader, pageContainerClass } from "@/components/school/page-header";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Switch } from "@/components/ui/switch";
import { errorMessage } from "@/lib/console/errors";
import { P } from "@/lib/console/permissions";
import { fetchCountries, queryKeys } from "@/lib/console/queries";
import {
  REQUIREMENTS_GC_MS,
  applyPatches,
  canMove,
  fetchRequirements,
  inListingOrder,
  minorsSwitchDisabled,
  planMove,
  requirementKeys,
  summarizeRequirements,
  type Direction,
  type Requirement,
  type RequirementPatch,
} from "@/lib/console/tutor-requirements";
import { useCan } from "./console-context";
import { CountrySelect } from "./marketplace-parts";
import { ProblemNotice } from "./problem-notice";
import { SECTION_ICONS } from "./section-icons";
import { EmptyNotice, ErrorNotice, LoadingRows } from "./states";
import { useSubmit } from "./use-submit";

/**
 * `/platform/tutor-requirements` (D51, D58): what a country asks of a tutor before verification. Per country the requirements are
 * listed in the order tutors see them; a platform administrator switches each one mandatory or not, marks the ones needed before a
 * tutor teaches children, and moves them up or down. An edit changes the rule only: verified tutors stay verified and nobody is
 * notified; it applies to the next submission and the next verification. The API refuses what a country must keep (its last
 * mandatory document, a minors rule on a requirement without a document) and its sentence is shown above the list. Needs
 * `platform.tutor_requirements.manage`; the API checks every call again.
 */
export function TutorRequirementsView() {
  const t = useTranslations("console.tutorRequirements");
  const allowed = useCan(P.tutorRequirementsManage);
  if (!allowed) return <NothingHere homeHref="/platform" />;
  return (
    <div className={pageContainerClass("narrow")}>
      <PageHeader icon={SECTION_ICONS.tutorRequirements} title={t("title")} description={t("subtitle")} />
      <EffectNotice />
      <Requirements />
    </div>
  );
}

function EffectNotice() {
  const t = useTranslations("console.tutorRequirements");
  return (
    <section aria-labelledby="effect-title" className="flex flex-col gap-2 rounded-2xl bg-accent/60 p-4 text-sm">
      <h2 id="effect-title" className="flex items-center gap-2 font-semibold text-accent-foreground">
        <InfoIcon className="size-4 text-primary" aria-hidden />
        {t("effect.title")}
      </h2>
      <ul className="ml-5 list-disc space-y-1 text-muted-foreground">
        <li>{t("effect.verified")}</li>
        <li>{t("effect.next")}</li>
        <li>{t("effect.minors")}</li>
        <li>{t("effect.lastMandatory")}</li>
      </ul>
    </section>
  );
}

function Requirements() {
  const t = useTranslations("console.tutorRequirements");
  const queryClient = useQueryClient();
  const countries = useQuery({ queryKey: queryKeys.countries, queryFn: fetchCountries, staleTime: 600_000 });
  const [chosen, setChosen] = useState("");
  // The first enabled country until one is chosen: no country is named in code.
  const country = chosen || countries.data?.[0]?.code || "";

  const list = useQuery({
    queryKey: requirementKeys.list(country),
    queryFn: () => fetchRequirements(country),
    enabled: country !== "",
    gcTime: REQUIREMENTS_GC_MS,
    retry: false,
  });

  const save = useSubmit<RequirementPatch[], void>({
    mutationFn: (patches) => applyPatches(country, patches),
    invalidate: [requirementKeys.all],
    successMessage: t("saved"),
    errorFallback: t("saveFailed"),
    toastOnError: false,
  });
  // A failed edit may have changed the first of two rows: always show what the API holds now.
  const run = (patches: RequirementPatch[]) => {
    if (patches.length === 0) return;
    save.mutate(patches, { onError: () => void queryClient.invalidateQueries({ queryKey: requirementKeys.all }) });
  };

  const rows = inListingOrder(list.data ?? []);
  const summary = summarizeRequirements(rows);

  return (
    <div className="flex flex-col gap-4">
      <CountrySelect value={country} onChange={setChosen} label={t("country")} testId="requirements-country" />
      {save.isError ? <ProblemNotice error={save.error} fallback={t("saveFailed")} /> : null}
      {countries.isError ? <ErrorNotice message={errorMessage(countries.error, t("loadFailed"))} onRetry={() => void countries.refetch()} /> : null}
      {country === "" ? (
        countries.isPending ? <LoadingRows rows={3} /> : null
      ) : list.isPending ? (
        <LoadingRows rows={4} />
      ) : list.isError ? (
        <ErrorNotice message={errorMessage(list.error, t("loadFailed"))} onRetry={() => void list.refetch()} />
      ) : rows.length === 0 ? (
        <EmptyNotice icon={FileTextIcon}>{t("empty")}</EmptyNotice>
      ) : (
        <>
          <p className="text-sm text-muted-foreground" data-testid="requirements-summary">
            {t("summary", { total: summary.total, mandatory: summary.mandatory, minors: summary.requiredForMinors })}
          </p>
          <ol aria-label={t("listLabel")} className="flex flex-col gap-3">
            {rows.map((row, index) => (
              <RequirementRow
                key={row.code}
                row={row}
                position={index + 1}
                count={rows.length}
                busy={save.isPending}
                onPatch={(body) => run([{ code: row.code, body }])}
                onMove={(direction) => run(planMove(rows, row.code, direction))}
              />
            ))}
          </ol>
        </>
      )}
    </div>
  );
}

export function RequirementRow({
  row,
  position,
  count,
  busy,
  onPatch,
  onMove,
}: {
  row: Requirement;
  position: number;
  count: number;
  busy: boolean;
  onPatch: (body: RequirementPatch["body"]) => void;
  onMove: (direction: Direction) => void;
}) {
  const t = useTranslations("console.tutorRequirements");
  const index = position - 1;
  const mandatoryId = `requirement-${row.code}-mandatory`;
  const minorsId = `requirement-${row.code}-minors`;
  return (
    <li className="flex flex-col gap-3 rounded-2xl border bg-card p-4 sm:flex-row sm:items-start sm:justify-between" data-testid={`requirement-${row.code}`}>
      <div className="flex min-w-0 flex-col gap-3">
        <div className="flex flex-wrap items-center gap-2">
          <span aria-hidden className="grid size-7 shrink-0 place-items-center rounded-full bg-muted text-sm font-semibold text-muted-foreground">
            {position}
          </span>
          <h3 className="font-semibold">{row.name}</h3>
          <Badge variant="outline">{row.requiresDocument ? t("documentNeeded") : t("noDocument")}</Badge>
        </div>
        <div className="flex min-h-11 items-center gap-3">
          <Switch id={mandatoryId} checked={row.mandatory} disabled={busy} aria-label={t("mandatoryFor", { name: row.name })} onCheckedChange={(mandatory) => onPatch({ mandatory })} />
          <label htmlFor={mandatoryId} className="text-sm font-medium">
            {t("mandatory")}
          </label>
        </div>
        <div className="flex flex-col gap-1">
          <div className="flex min-h-11 items-center gap-3">
            <Switch
              id={minorsId}
              checked={row.requiredForMinors}
              disabled={busy || minorsSwitchDisabled(row)}
              aria-label={t("minorsFor", { name: row.name })}
              onCheckedChange={(requiredForMinors) => onPatch({ requiredForMinors })}
            />
            <label htmlFor={minorsId} className="flex items-center gap-2 text-sm font-medium">
              <BabyIcon className="size-4 text-muted-foreground" aria-hidden />
              {t("minors")}
            </label>
          </div>
          <p className="text-sm text-muted-foreground">{minorsSwitchDisabled(row) ? t("minorsNoDocument") : t("minorsHint")}</p>
        </div>
      </div>
      <div className="flex shrink-0 gap-1">
        <Button type="button" variant="outline" size="icon" disabled={busy || !canMove(count, index, "up")} aria-label={t("moveUp", { name: row.name })} onClick={() => onMove("up")}>
          <ArrowUpIcon aria-hidden />
        </Button>
        <Button type="button" variant="outline" size="icon" disabled={busy || !canMove(count, index, "down")} aria-label={t("moveDown", { name: row.name })} onClick={() => onMove("down")}>
          <ArrowDownIcon aria-hidden />
        </Button>
      </div>
    </li>
  );
}
