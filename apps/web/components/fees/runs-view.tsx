"use client";

import { PlayIcon, PlusIcon, WorkflowIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { useFormatDate } from "@/components/calendar-preference";
import { FormField } from "@/components/console/form-field";
import { useSubmit } from "@/components/console/use-submit";
import { SelectField } from "@/components/school/fields";
import { FormDialog } from "@/components/school/form-dialog";
import { useSchool } from "@/components/school/school-context";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { Link, useRouter } from "@/i18n/navigation";
import { unwrap } from "@/lib/api-error";
import { getBrowserApi } from "@/lib/api-client";
import { fieldErrors } from "@/lib/console/errors";
import { canManageFees } from "@/lib/fees/access";
import { buildRun, periodDateFromKey, type RunForm, type FormError } from "@/lib/fees/forms";
import { BILLING_CYCLES, fetchRuns, fk, type BillingCycle, type Run, type RunFilters } from "@/lib/fees/queries";
import { runStage, type RunStage } from "@/lib/fees/view";
import { localDateIn } from "@/lib/attendance/dates";
import { ListBody, ToneBadge, useFeeList, useProblemMessage } from "./fees-ui";
import { useStructureOptions } from "./lookups";

const STAGE_TONE: Record<RunStage, "neutral" | "good" | "warn" | "bad"> = {
  preview: "neutral",
  awaiting: "warn",
  queued: "neutral",
  running: "neutral",
  done: "good",
  failed: "bad",
  cancelled: "neutral",
};

export function RunStageBadge({ run }: { run: Pick<Run, "dryRun" | "status" | "awaitingApproval"> }) {
  const tStage = useTranslations("school.fees.runs.stage");
  const stage = runStage(run);
  return <ToneBadge tone={STAGE_TONE[stage]}>{tStage(stage)}</ToneBadge>;
}

type Kind = "" | "SCHEDULE" | "MANUAL" | "DRY";

/** Invoice runs: the ones the schedules made, the manual ones and the dry runs (a count of what a run would bill). */
export function RunsView() {
  const t = useTranslations("school.fees.runs");
  const { school, permissions } = useSchool();
  const manage = canManageFees(permissions);
  const format = useFormatDate();
  const structures = useStructureOptions();
  const [kind, setKind] = useState<Kind>("");
  const [creating, setCreating] = useState(false);
  const filters: RunFilters = kind === "DRY" ? { dryRun: true } : kind ? { trigger: kind, dryRun: false } : {};
  const list = useFeeList(fk.runs(school.id, filters), (cursor) => fetchRuns(school.id, filters, cursor));
  const base = `/s/${school.slug}/fees`;
  const structureName = (id: string) => structures.data?.items.find((s) => s.id === id)?.name ?? "";
  const add = manage ? (
    <Button onClick={() => setCreating(true)}>
      <PlusIcon className="size-4" aria-hidden />
      {t("new")}
    </Button>
  ) : null;

  return (
    <div className="flex flex-col gap-4">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <p className="max-w-3xl text-muted-foreground">{t("intro")}</p>
        {add}
      </div>
      <div className="max-w-xs">
        <SelectField
          label={t("filters.kind")}
          value={kind}
          onChange={(value) => setKind(value as Kind)}
          noneLabel={t("filters.all")}
          options={[
            { value: "SCHEDULE", label: t("kind.SCHEDULE") },
            { value: "MANUAL", label: t("kind.MANUAL") },
            { value: "DRY", label: t("kind.DRY") },
          ]}
        />
      </div>
      <ListBody list={list} loadFailed={t("loadFailed")} empty={t("empty")} emptyIcon={WorkflowIcon} emptyAction={add}>
        {(rows: Run[]) => (
          <div className="rounded-2xl border">
            <Table>
              <TableHeader>
                <TableRow>
                  <TableHead>{t("columns.date")}</TableHead>
                  <TableHead>{t("columns.structure")}</TableHead>
                  <TableHead>{t("columns.kind")}</TableHead>
                  <TableHead className="text-end">{t("columns.billed")}</TableHead>
                  <TableHead className="text-end">{t("columns.skipped")}</TableHead>
                  <TableHead>{t("columns.status")}</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {rows.map((run) => (
                  <TableRow key={run.id}>
                    <TableCell>
                      <Link href={`${base}/runs/${run.id}`} className="inline-flex min-h-11 items-center font-semibold text-primary underline-offset-4 hover:underline">
                        {format(run.issueDate)}
                      </Link>
                    </TableCell>
                    <TableCell className="whitespace-normal">
                      {structureName(run.feeStructureId)}
                      <span className="text-muted-foreground"> · {t(`cycles.${run.billingCycle}`)}</span>
                    </TableCell>
                    <TableCell>{run.dryRun ? t("kind.DRY") : t(`kind.${run.trigger}`)}</TableCell>
                    <TableCell className="text-end tabular-nums">{run.invoicesCreated}</TableCell>
                    <TableCell className="text-end tabular-nums">{run.invoicesSkipped}</TableCell>
                    <TableCell>
                      <RunStageBadge run={run} />
                    </TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          </div>
        )}
      </ListBody>
      {creating ? <RunDialog onClose={() => setCreating(false)} /> : null}
    </div>
  );
}

/**
 * Starts a manual run. Without `dryRun` it is a dry run (nothing is written, the counts come back); with the dry run of the
 * same structure, cycle and period it is the real run, which waits for a second person's approval unless the school allows
 * one person to do both (the API decides and the run page shows which).
 */
export function RunDialog({ dryRun, onClose }: { dryRun?: Run; onClose: () => void }) {
  const t = useTranslations("school.fees.runs");
  const tv = useTranslations("school.fees.validation");
  const { school } = useSchool();
  const router = useRouter();
  const problem = useProblemMessage();
  const structures = useStructureOptions("ACTIVE");
  const [form, setForm] = useState<RunForm>({
    feeStructureId: dryRun?.feeStructureId ?? "",
    billingCycle: dryRun?.billingCycle ?? "MONTHLY",
    periodDate: dryRun ? periodDateFromKey(dryRun.billingKey) || localDateIn(school.timezone, new Date()) : "",
    dueAfterDays: "",
  });
  const [errors, setErrors] = useState<Record<string, FormError>>({});
  const real = dryRun !== undefined;

  const save = useSubmit({
    mutationFn: async (_: void, idempotencyKey) => {
      const built = buildRun(form, dryRun ? { dryRun: false, dryRunId: dryRun.id } : { dryRun: true });
      if (!built.ok) throw new Error("invalid");
      return unwrap(
        await getBrowserApi().POST("/api/v1/schools/{schoolId}/fees/runs", {
          params: { path: { schoolId: school.id } },
          headers: { "Idempotency-Key": idempotencyKey },
          body: built.body,
        }),
      );
    },
    invalidate: [fk.all(school.id)],
    errorFallback: t("saveFailed"),
    toastOnError: false,
    onSuccess: (run) => {
      onClose();
      router.push(`/s/${school.slug}/fees/runs/${run.id}`);
    },
  });
  const server = fieldErrors(save.error);
  const message = (field: string) => (errors[field] ? tv(errors[field]) : (server[field] ?? null));

  function submit() {
    const built = buildRun(form, dryRun ? { dryRun: false, dryRunId: dryRun.id } : { dryRun: true });
    if (!built.ok) {
      setErrors(built.errors);
      return;
    }
    setErrors({});
    save.mutate();
  }

  return (
    <FormDialog
      icon={real ? PlayIcon : WorkflowIcon}
      title={real ? t("realTitle") : t("new")}
      description={real ? t("realHint") : t("newHint")}
      submitLabel={real ? t("billForReal") : t("preview")}
      pending={save.isPending}
      error={save.isError && Object.keys(server).length === 0 ? problem(save.error, t("saveFailed")) : null}
      onSubmit={submit}
      onClose={onClose}
    >
      <SelectField
        label={t("fields.structure")}
        value={form.feeStructureId}
        onChange={(value) => setForm({ ...form, feeStructureId: value })}
        placeholder={t("fields.pick")}
        disabled={real}
        error={message("feeStructureId")}
        options={(structures.data?.items ?? []).map((s) => ({ value: s.id, label: s.name }))}
      />
      <SelectField
        label={t("fields.cycle")}
        value={form.billingCycle}
        onChange={(value) => setForm({ ...form, billingCycle: value as BillingCycle })}
        disabled={real}
        options={BILLING_CYCLES.map((c) => ({ value: c, label: t(`cycles.${c}`) }))}
      />
      <FormField label={t("fields.periodDate")} hint={t("fields.periodDateHint")} error={message("periodDate")}>
        {(props) => <Input {...props} type="date" value={form.periodDate} onChange={(e) => setForm({ ...form, periodDate: e.target.value })} />}
      </FormField>
      <FormField label={t("fields.dueAfterDays")} hint={t("fields.dueAfterDaysHint")} error={message("dueAfterDays")}>
        {(props) => <Input {...props} inputMode="numeric" value={form.dueAfterDays} onChange={(e) => setForm({ ...form, dueAfterDays: e.target.value })} />}
      </FormField>
    </FormDialog>
  );
}
