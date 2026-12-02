"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { ArrowLeftIcon, HashIcon, ListOrderedIcon, PlayIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { toast } from "sonner";
import { useDisplayPlace } from "@/components/display-context";
import { FormField } from "@/components/console/form-field";
import { ProblemNotice } from "@/components/console/problem-notice";
import { EmptyNotice, ErrorNotice, LoadingRows } from "@/components/console/states";
import { useSubmit } from "@/components/console/use-submit";
import { ConfirmDialog } from "@/components/school/confirm-dialog";
import { CheckboxField, SelectField } from "@/components/school/fields";
import { PageHeader, pageContainerClass } from "@/components/school/page-header";
import { RequirePermission } from "@/components/school/require-permission";
import { useSchool } from "@/components/school/school-context";
import { StatTile } from "@/components/school/stat-tile";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import { Input } from "@/components/ui/input";
import { Link } from "@/i18n/navigation";
import { localDateIn } from "@/lib/attendance/dates";
import { errorMessage } from "@/lib/console/errors";
import {
  EMPTY_FORMAT_FORM,
  GENERATION_CHANGED,
  PREFIX_MAX,
  RESET_POLICIES,
  SEQ_WIDTH,
  confirmedRunRequest,
  dryRunRequest,
  formFromFormat,
  parseFormatForm,
  replacesActive,
  splitFormats,
  summarizeGeneration,
  yearOf,
  type FormatErrors,
  type FormatForm,
  type Generation,
  type NumberFormat,
} from "@/lib/idcards/format";
import { hasProblemCode } from "@/lib/console/errors";
import { settingsPath } from "@/lib/idcards/cards";
import { isFeatureOff } from "@/lib/idcards/problems";
import { createFormat, deactivateFormat, fetchFormats, generateNumbers, ik, IDCARDS_GC_MS, previewFormat } from "@/lib/idcards/queries";
import { SP } from "@/lib/school/access";
import { fetchCampuses, sk } from "@/lib/school/queries";
import { FeatureOffNotice } from "./id-cards-view";

/**
 * Student numbers (school settings): the number format with a preview of the next numbers, activating a new format (it
 * replaces the active one of its scope; the sequence continues, a number is never reused) and bulk numbering of the students
 * who have none (a dry run first, then the confirmed run that carries the dry run's count). A number is an identifier, never a
 * credential: it appears here and on the card, never in a URL.
 */
export function StudentNumbersView() {
  return (
    <RequirePermission anyOf={[SP.idcardsManage]}>
      <StudentNumbersBody />
    </RequirePermission>
  );
}

function StudentNumbersBody() {
  const t = useTranslations("school.idcards.numbers");
  const { school } = useSchool();
  const formats = useQuery({ queryKey: ik.formats(school.id), queryFn: () => fetchFormats(school.id), gcTime: IDCARDS_GC_MS, retry: false });
  const back = (
    <Button asChild variant="outline">
      <Link href={settingsPath(school.slug)}>
        <ArrowLeftIcon className="size-4 rtl:rotate-180" aria-hidden />
        {t("back")}
      </Link>
    </Button>
  );

  if (formats.isPending) return <LoadingRows rows={4} />;
  if (formats.isError) return isFeatureOff(formats.error) ? <FeatureOffNotice /> : <ErrorNotice message={errorMessage(formats.error, t("loadFailed"))} onRetry={() => void formats.refetch()} />;

  return (
    <div className={pageContainerClass("narrow")} data-testid="student-numbers-page">
      <PageHeader icon={HashIcon} title={t("title")} description={t("subtitle")} actions={back} />
      <FormatsCard formats={formats.data} />
      <NewFormatCard formats={formats.data} />
      <BulkNumberingCard hasFormat={formats.data.some((f) => f.active)} />
    </div>
  );
}

function FormatsCard({ formats }: { formats: readonly NumberFormat[] }) {
  const t = useTranslations("school.idcards.numbers");
  const { school } = useSchool();
  const queryClient = useQueryClient();
  const { active, history } = splitFormats(formats);
  const [deactivating, setDeactivating] = useState<NumberFormat | null>(null);
  const deactivate = useMutation({
    gcTime: 0,
    mutationFn: (format: NumberFormat) => deactivateFormat(school.id, format.id),
    onSuccess: () => {
      setDeactivating(null);
      toast.success(t("deactivated"));
      void queryClient.invalidateQueries({ queryKey: ik.formats(school.id) });
    },
  });
  return (
    <Card>
      <CardHeader>
        <CardTitle className="text-lg">{t("activeTitle")}</CardTitle>
      </CardHeader>
      <CardContent className="flex flex-col gap-3">
        {active.length === 0 ? (
          <EmptyNotice icon={HashIcon}>{t("noneActive")}</EmptyNotice>
        ) : (
          <ul className="flex flex-col gap-2" data-testid="number-formats-active">
            {active.map((format) => (
              <li key={format.id} className="flex flex-wrap items-center gap-x-3 gap-y-2 rounded-xl border px-3 py-2 text-sm">
                <div className="min-w-0 flex-1">
                  <p className="flex flex-wrap items-center gap-2 font-semibold">
                    <Badge variant={format.campusId ? "secondary" : "default"}>{format.campusId ? t("campusFormat") : t("schoolFormat")}</Badge>
                    {format.nextNumber ? (
                      <span>
                        {t("next")} <span className="font-mono" data-testid="next-number">{format.nextNumber}</span>
                      </span>
                    ) : null}
                  </p>
                  <p className="text-muted-foreground">{describeFormat(format, t)}</p>
                </div>
                <Button variant="outline" size="sm" className="min-h-11 text-destructive" onClick={() => setDeactivating(format)}>
                  {t("deactivate")}
                </Button>
              </li>
            ))}
          </ul>
        )}
        {history.length > 0 ? (
          <details className="text-sm">
            <summary className="min-h-11 cursor-pointer py-2 font-semibold">{t("history", { count: history.length })}</summary>
            <ul className="flex flex-col gap-1 pt-1 text-muted-foreground">
              {history.map((format) => (
                <li key={format.id}>{describeFormat(format, t)}</li>
              ))}
            </ul>
          </details>
        ) : null}
      </CardContent>
      {deactivating ? (
        <ConfirmDialog
          title={t("deactivateTitle")}
          description={t("deactivateBody")}
          confirmLabel={t("deactivate")}
          pending={deactivate.isPending}
          error={deactivate.isError ? errorMessage(deactivate.error, t("failed")) : null}
          onConfirm={() => deactivate.mutate(deactivating)}
          onClose={() => setDeactivating(null)}
        />
      ) : null}
    </Card>
  );
}

/** One line that says what a format is: prefix, year, width, check digit and reset. */
function describeFormat(format: NumberFormat, t: ReturnType<typeof useTranslations<"school.idcards.numbers">>): string {
  const parts = [
    format.prefix ? t("partPrefix", { prefix: format.prefix }) : t("partNoPrefix"),
    format.includeYear ? t("partYear") : t("partNoYear"),
    t("partWidth", { width: format.seqWidth }),
    format.checkDigit ? t("partCheck") : t("partNoCheck"),
    format.resetPolicy === "YEARLY" ? t("partYearly") : t("partNever"),
  ];
  return parts.join(" · ");
}

function NewFormatCard({ formats }: { formats: readonly NumberFormat[] }) {
  const t = useTranslations("school.idcards.numbers");
  const { school } = useSchool();
  const zone = useDisplayPlace()?.timeZone ?? school.timezone;
  const [year] = useState(() => yearOf(localDateIn(zone, new Date())));
  const queryClient = useQueryClient();
  const [form, setForm] = useState<FormatForm>(() => {
    const current = splitFormats(formats).active[0];
    return current ? formFromFormat(current) : EMPTY_FORMAT_FORM;
  });
  const [errors, setErrors] = useState<FormatErrors>({});
  const [confirming, setConfirming] = useState(false);
  const campuses = useQuery({ queryKey: sk.campuses(school.id), queryFn: () => fetchCampuses(school.id), gcTime: IDCARDS_GC_MS, retry: false });
  const campusOptions = campuses.data?.items ?? [];
  const parsed = parseFormatForm(form);
  const replaced = replacesActive(formats, form.campusId);

  const preview = useMutation({
    gcTime: 0,
    mutationFn: async () => {
      if (!parsed.ok) throw new Error("invalid");
      return previewFormat(school.id, parsed.body, year);
    },
  });
  const activate = useSubmit({
    mutationFn: async (_: void, key) => {
      if (!parsed.ok) throw new Error("invalid");
      return createFormat(school.id, parsed.body, key);
    },
    invalidate: [ik.formats(school.id)],
    successMessage: t("activated"),
    errorFallback: t("failed"),
    toastOnError: false,
    onSuccess: () => {
      setConfirming(false);
      preview.reset();
      void queryClient.invalidateQueries({ queryKey: ik.allLists(school.id) });
    },
  });

  const change = (next: Partial<FormatForm>) => {
    setForm((f) => ({ ...f, ...next }));
    preview.reset();
  };

  return (
    <Card>
      <CardHeader>
        <CardTitle className="text-lg">{t("newTitle")}</CardTitle>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        <p className="text-sm text-muted-foreground">{t("newIntro")}</p>
        <div className="grid gap-4 sm:grid-cols-2">
          <FormField label={t("prefix")} hint={t("prefixHint", { max: PREFIX_MAX })} error={errors.prefix ? t("errors.prefix", { max: PREFIX_MAX }) : null}>
            {(props) => <Input {...props} autoComplete="off" autoCapitalize="characters" maxLength={PREFIX_MAX + 4} className="font-mono" value={form.prefix} onChange={(e) => change({ prefix: e.target.value })} />}
          </FormField>
          <FormField label={t("width")} hint={t("widthHint", { min: SEQ_WIDTH.min, max: SEQ_WIDTH.max })} error={errors.seqWidth ? t("errors.width", { min: SEQ_WIDTH.min, max: SEQ_WIDTH.max }) : null}>
            {(props) => <Input {...props} inputMode="numeric" autoComplete="off" value={form.seqWidth} onChange={(e) => change({ seqWidth: e.target.value })} />}
          </FormField>
        </div>
        <div className="grid gap-x-4 sm:grid-cols-2">
          <CheckboxField label={t("includeYear")} hint={t("includeYearHint")} checked={form.includeYear} onChange={(v) => change({ includeYear: v })} />
          <CheckboxField label={t("checkDigit")} hint={t("checkDigitHint")} checked={form.checkDigit} onChange={(v) => change({ checkDigit: v })} />
        </div>
        <div className="grid gap-4 sm:grid-cols-2">
          <SelectField
            label={t("reset")}
            value={form.resetPolicy}
            onChange={(v) => change({ resetPolicy: v === "YEARLY" ? "YEARLY" : "NEVER" })}
            error={errors.resetPolicy ? t("errors.needsYear") : null}
            options={RESET_POLICIES.map((p) => ({ value: p, label: t(`resetPolicy.${p}`) }))}
          />
          {campusOptions.length > 0 ? (
            <SelectField
              label={t("campus")}
              hint={t("campusHint")}
              value={form.campusId}
              onChange={(v) => change({ campusId: v })}
              noneLabel={t("wholeSchool")}
              options={campusOptions.map((c) => ({ value: c.id, label: c.name }))}
            />
          ) : null}
        </div>
        {replaced ? (
          <p role="note" className="rounded-xl bg-muted p-3 text-sm font-medium" data-testid="format-replaces">
            {t("replaces")}
          </p>
        ) : null}
        {preview.data ? (
          <div className="rounded-xl border p-3" data-testid="format-preview">
            <h3 className="text-sm font-semibold">{t("previewTitle", { year: preview.data.year })}</h3>
            <ul className="flex flex-wrap gap-2 pt-2">
              {preview.data.examples.map((example) => (
                <li key={example} className="rounded-lg bg-accent px-2.5 py-1 font-mono text-sm text-accent-foreground">
                  {example}
                </li>
              ))}
            </ul>
            <p className="pt-2 text-sm text-muted-foreground">{t("previewNote")}</p>
          </div>
        ) : null}
        {preview.isError && preview.error.message !== "invalid" ? <ProblemNotice error={preview.error} fallback={t("failed")} /> : null}
        <div className="flex flex-wrap gap-2">
          <Button
            variant="outline"
            disabled={preview.isPending}
            onClick={() => {
              setErrors(parsed.ok ? {} : parsed.errors);
              if (parsed.ok) preview.mutate();
            }}
            data-testid="format-preview-button"
          >
            {t("preview")}
          </Button>
          <Button
            onClick={() => {
              setErrors(parsed.ok ? {} : parsed.errors);
              if (parsed.ok) setConfirming(true);
            }}
            data-testid="format-activate-button"
          >
            {t("activate")}
          </Button>
        </div>
      </CardContent>
      {confirming ? (
        <ConfirmDialog
          title={t("activateTitle")}
          description={replaced ? t("activateReplaceBody") : t("activateBody")}
          confirmLabel={t("activate")}
          destructive={false}
          pending={activate.isPending}
          error={activate.isError ? errorMessage(activate.error, t("failed")) : null}
          onConfirm={() => activate.mutate()}
          onClose={() => setConfirming(false)}
        />
      ) : null}
    </Card>
  );
}

/**
 * Bulk numbering: the dry run lists the order and the first and last number and changes nothing; the confirmed run carries
 * the count the dry run showed (a 409 means the count moved: look again). The names of the list live in this component's
 * memory only (`gcTime: 0`).
 */
function BulkNumberingCard({ hasFormat }: { hasFormat: boolean }) {
  const t = useTranslations("school.idcards.numbers.bulk");
  const { school } = useSchool();
  const queryClient = useQueryClient();
  const [confirming, setConfirming] = useState(false);
  const [done, setDone] = useState<Generation | null>(null);

  const dry = useMutation({
    gcTime: 0,
    mutationFn: () => generateNumbers(school.id, dryRunRequest()),
    onMutate: () => setDone(null),
  });
  const run = useMutation({
    gcTime: 0,
    mutationFn: async (shown: Generation) => generateNumbers(school.id, confirmedRunRequest(shown)),
    onSuccess: (result) => {
      setConfirming(false);
      setDone(result);
      dry.reset();
      void queryClient.invalidateQueries({ queryKey: ik.formats(school.id) });
      void queryClient.invalidateQueries({ queryKey: sk.students(school.id) });
    },
    onError: (error) => {
      // The count moved since the dry run: the dialog closes and the person looks again.
      if (hasProblemCode(error, GENERATION_CHANGED)) setConfirming(false);
    },
  });

  const shown = dry.data;
  const summary = shown ? summarizeGeneration(shown) : null;

  return (
    <Card>
      <CardHeader>
        <CardTitle className="flex items-center gap-2 text-lg">
          <ListOrderedIcon className="size-5" aria-hidden />
          {t("title")}
        </CardTitle>
      </CardHeader>
      <CardContent className="flex flex-col gap-4" data-testid="bulk-numbering">
        <p className="text-sm text-muted-foreground">{t("intro")}</p>
        {!hasFormat ? <p className="rounded-xl bg-muted/60 p-3 text-sm text-muted-foreground">{t("needsFormat")}</p> : null}
        <div>
          <Button variant="outline" disabled={!hasFormat || dry.isPending} onClick={() => dry.mutate()} data-testid="bulk-dry-run">
            {t("check")}
          </Button>
        </div>
        {dry.isError ? <ProblemNotice error={dry.error} fallback={t("failed")} /> : null}
        {run.isError && !confirming ? <ProblemNotice error={run.error} fallback={t("failed")} /> : null}
        {summary && shown ? (
          <div className="flex flex-col gap-3" data-testid="bulk-plan">
            {summary.total === 0 ? (
              <EmptyNotice icon={HashIcon}>{summary.withoutFormat > 0 ? t("noneNeedFormat", { count: summary.withoutFormat }) : t("nobody")}</EmptyNotice>
            ) : (
              <>
                <div className="grid gap-3 sm:grid-cols-3">
                  <StatTile icon={HashIcon} tone="grape" value={summary.total} label={t("total")} testId="bulk-total" />
                  <StatTile icon={PlayIcon} tone="meadow" value={<span className="font-mono text-lg">{summary.first}</span>} label={t("first")} />
                  <StatTile icon={PlayIcon} tone="sky" value={<span className="font-mono text-lg">{summary.last}</span>} label={t("last")} />
                </div>
                <p className="text-sm text-muted-foreground">{t("order")}</p>
                <ol className="max-h-72 divide-y overflow-y-auto rounded-xl border text-sm" data-testid="bulk-order" tabIndex={0} aria-label={t("order")}>
                  {shown.order.map((item) => (
                    <li key={item.studentId} className="flex items-center justify-between gap-3 px-3 py-2">
                      <span className="min-w-0 break-words">{item.displayName}</span>
                      <span className="shrink-0 font-mono">{item.number}</span>
                    </li>
                  ))}
                </ol>
                {shown.orderTruncated ? <p className="text-sm text-muted-foreground">{t("truncated", { count: shown.order.length })}</p> : null}
                {summary.needsMoreCalls ? <p className="text-sm font-medium">{t("moreCalls", { batch: summary.batch })}</p> : null}
                {summary.withoutFormat > 0 ? <p className="text-sm text-muted-foreground">{t("withoutFormat", { count: summary.withoutFormat })}</p> : null}
                <div>
                  <Button disabled={!summary.canRun || run.isPending} onClick={() => setConfirming(true)} data-testid="bulk-run">
                    <PlayIcon className="size-4" aria-hidden />
                    {t("run", { count: summary.batch })}
                  </Button>
                </div>
              </>
            )}
          </div>
        ) : null}
        {done ? (
          <p role="status" className="rounded-xl bg-meadow-100 p-3 text-sm font-medium text-meadow-800 dark:bg-meadow-900/60 dark:text-meadow-200" data-testid="bulk-done">
            {t("done", { count: done.batch })}
            {done.total > done.batch ? ` ${t("doneMore", { count: done.total - done.batch })}` : ""}
          </p>
        ) : null}
      </CardContent>
      {confirming && shown ? (
        <ConfirmDialog
          title={t("confirmTitle", { count: summary?.batch ?? 0 })}
          description={t("confirmBody")}
          confirmLabel={t("confirm")}
          destructive={false}
          pending={run.isPending}
          error={run.isError ? errorMessage(run.error, t("failed")) : null}
          onConfirm={() => run.mutate(shown)}
          onClose={() => setConfirming(false)}
        />
      ) : null}
    </Card>
  );
}
