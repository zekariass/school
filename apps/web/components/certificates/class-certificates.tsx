"use client";

import { keepPreviousData, useQuery } from "@tanstack/react-query";
import { ArrowLeftIcon, AwardIcon, Loader2Icon, PrinterIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { memo, useCallback, useMemo, useState } from "react";
import { printPageCss, type CertificateModel } from "@school/certificates";
import { EmptyNotice, ErrorNotice, LoadingRows } from "@/components/console/states";
import { PageHeader, pageContainerClass } from "@/components/school/page-header";
import { SelectField } from "@/components/school/fields";
import { useSchool } from "@/components/school/school-context";
import { Button } from "@/components/ui/button";
import { Link, useRouter } from "@/i18n/navigation";
import { classCertificatesPath } from "@/lib/certificates/paths";
import { ck, CERT_GC_MS, fetchClassCertificates } from "@/lib/certificates/queries";
import { modelOf } from "@/lib/certificates/texts";
import { errorMessage } from "@/lib/console/errors";
import { fetchBadges, pk } from "@/lib/points/queries";
import { cn } from "@/lib/utils";
import { CertificateFace, CertificateStyles } from "./certificate-face";
import { CertificateLanguageField } from "./language-field";
import { FIT_PRINT_CSS, ScaledSheet } from "./scaled-sheet";
import { useCertificateTexts } from "./texts-provider";
import { usePrintGate } from "./use-print-gate";
import { mayRetry } from "@/lib/certificates/retry";

/**
 * The certificates of one badge for a class, one to a page (C3.5: the class's teachers and points managers; never families).
 * Everybody who holds the badge is ticked: untick the ones that are not to be printed (the person's choice, not a policy). The
 * badge is the only thing in the address (an id); names live in TanStack memory only.
 */
export function ClassCertificatesView({ classId, badgeId }: { classId: string; badgeId: string | undefined }) {
  const t = useTranslations("school.certificates.sheet");
  const { school } = useSchool();
  const router = useRouter();
  const badges = useQuery({ queryKey: pk.badges(school.id), queryFn: () => fetchBadges(school.id), gcTime: CERT_GC_MS, staleTime: 60_000 });

  return (
    <div className={pageContainerClass("wide", "print:max-w-none print:gap-0")}>
      <div className="flex flex-col gap-6 print:hidden">
        <Button asChild variant="ghost" className="self-start">
          <Link href={`/s/${encodeURIComponent(school.slug)}/classes/${encodeURIComponent(classId)}`}>
            <ArrowLeftIcon className="rtl:rotate-180" aria-hidden />
            {t("back")}
          </Link>
        </Button>
        <PageHeader icon={AwardIcon} title={t("title")} description={t("intro")} />
        {badges.isPending ? (
          <LoadingRows rows={1} />
        ) : badges.isError ? (
          <ErrorNotice message={errorMessage(badges.error, t("badgesFailed"))} onRetry={mayRetry(badges.error) ? () => void badges.refetch() : undefined} />
        ) : badges.data.length === 0 ? (
          <EmptyNotice icon={AwardIcon}>{t("noBadges")}</EmptyNotice>
        ) : (
          <SelectField
            label={t("badge")}
            value={badgeId ?? ""}
            placeholder={t("chooseBadge")}
            onChange={(id) => router.replace(classCertificatesPath(school.slug, classId, id || undefined))}
            options={badges.data.map((b) => ({ value: b.id, label: b.name }))}
            className="max-w-md"
          />
        )}
      </div>
      {badgeId ? <Sheet schoolId={school.id} classId={classId} badgeId={badgeId} /> : null}
    </div>
  );
}

function Sheet({ schoolId, classId, badgeId }: { schoolId: string; classId: string; badgeId: string }) {
  const t = useTranslations("school.certificates.sheet");
  const texts = useCertificateTexts();
  const [language, setLanguage] = useState<string | undefined>(undefined);
  /** The people the teacher took off the list: everybody else is printed. */
  const [skipped, setSkipped] = useState<ReadonlySet<string>>(new Set());
  const [ready, setReady] = useState<ReadonlySet<string>>(new Set());
  const sheet = useQuery({
    queryKey: ck.sheet(schoolId, classId, badgeId, language),
    queryFn: () => fetchClassCertificates(schoolId, classId, badgeId, language),
    gcTime: CERT_GC_MS,
    placeholderData: keepPreviousData,
    staleTime: 60_000,
  });
  const data = sheet.data;
  const models = useMemo(() => (data?.certificates ?? []).map((c) => ({ id: c.studentId, name: c.studentName, model: modelOf(c, texts) })), [data, texts]);
  const chosen = useMemo(() => models.filter((m) => !skipped.has(m.id)), [models, skipped]);
  const report = useCallback((id: string, isReady: boolean) => {
    setReady((now) => {
      if (now.has(id) === isReady) return now;
      const next = new Set(now);
      if (isReady) next.add(id);
      else next.delete(id);
      return next;
    });
  }, []);
  const allReady = chosen.every((m) => ready.has(m.id));
  const canPrint = usePrintGate(allReady, chosen.length > 0 && !sheet.isPlaceholderData);
  const first = chosen[0]?.model ?? models[0]?.model ?? null;

  if (sheet.isPending) return <LoadingRows rows={4} />;
  if (sheet.isError && !data) return <ErrorNotice message={errorMessage(sheet.error, t("loadFailed"))} onRetry={mayRetry(sheet.error) ? () => void sheet.refetch() : undefined} />;
  if (!data) return null;
  if (models.length === 0) return <EmptyNotice icon={AwardIcon}>{t("nobody")}</EmptyNotice>;

  const toggle = (id: string, on: boolean) =>
    setSkipped((now) => {
      const next = new Set(now);
      if (on) next.delete(id);
      else next.add(id);
      return next;
    });

  return (
    <div className="flex flex-col gap-6">
      {first ? <CertificateStyles extraCss={`${printPageCss(first.page)}${FIT_PRINT_CSS}`} /> : null}
      <div className="grid gap-6 print:hidden lg:grid-cols-[minmax(0,20rem)_minmax(0,1fr)]">
        <section aria-labelledby="cert-holders" className="flex flex-col gap-3">
          <div className="flex flex-wrap items-center justify-between gap-2">
            <h2 id="cert-holders" className="text-lg font-bold">
              {t("holders", { count: models.length })}
            </h2>
            <div className="flex gap-2">
              <Button variant="outline" size="sm" className="min-h-11" onClick={() => setSkipped(new Set())} disabled={skipped.size === 0}>
                {t("all")}
              </Button>
              <Button variant="outline" size="sm" className="min-h-11" onClick={() => setSkipped(new Set(models.map((m) => m.id)))} disabled={skipped.size === models.length}>
                {t("none")}
              </Button>
            </div>
          </div>
          {data.truncated ? (
            <p role="note" className="rounded-xl bg-warning/15 p-3 text-sm font-medium" data-testid="certificates-truncated">
              {t("truncated", { count: models.length })}
            </p>
          ) : null}
          <ul className="flex max-h-[28rem] flex-col overflow-y-auto rounded-2xl border bg-card">
            {models.map((m) => (
              <li key={m.id} className="border-b last:border-b-0">
                <label className="flex min-h-11 cursor-pointer items-center gap-3 px-3 py-2">
                  <input type="checkbox" className="size-5 shrink-0 accent-primary" checked={!skipped.has(m.id)} onChange={(e) => toggle(m.id, e.target.checked)} />
                  <span className={cn("min-w-0 break-words", skipped.has(m.id) && "text-muted-foreground line-through")}>{m.name}</span>
                </label>
              </li>
            ))}
          </ul>
        </section>
        <section aria-label={t("preview")} className="flex min-w-0 flex-col gap-3">
          <div className="flex flex-wrap items-end justify-between gap-3">
            {data.languages.length > 1 ? (
              <CertificateLanguageField languages={data.languages} value={data.language} onChange={setLanguage} disabled={sheet.isFetching} className="min-w-44" />
            ) : (
              <span />
            )}
            <Button size="lg" onClick={() => window.print()} disabled={!canPrint} data-testid="certificates-print">
              {canPrint ? <PrinterIcon aria-hidden /> : chosen.length > 0 ? <Loader2Icon className="animate-spin motion-reduce:animate-none" aria-hidden /> : <PrinterIcon aria-hidden />}
              {chosen.length === 0 ? t("print") : canPrint ? t("printCount", { count: chosen.length }) : t("preparing")}
            </Button>
          </div>
          {sheet.isError ? <ErrorNotice message={errorMessage(sheet.error, t("loadFailed"))} onRetry={mayRetry(sheet.error) ? () => void sheet.refetch() : undefined} /> : null}
          {chosen.length === 0 ? <p role="status" className="rounded-xl bg-muted p-3 text-sm font-medium">{t("chooseSome")}</p> : null}
          {first ? (
            <ScaledSheet page={first.page}>
              <CertificateFace model={chosen[0]?.model ?? first} variant="SMALL" />
            </ScaledSheet>
          ) : null}
          <p className="text-sm text-muted-foreground">{t("previewNote")}</p>
        </section>
      </div>
      {/* The pages themselves: one certificate to a sheet, in the order of the list. Nothing of it is seen on the screen. */}
      <div className="hidden print:block" aria-hidden="true" data-testid="certificate-pages">
        {chosen.map((m) => (
          <ReportingFace key={m.id} id={m.id} model={m.model} report={report} />
        ))}
      </div>
    </div>
  );
}

const ReportingFace = memo(function ReportingFace({ id, model, report }: { id: string; model: CertificateModel; report: (id: string, ready: boolean) => void }) {
  const onReady = useCallback((isReady: boolean) => report(id, isReady), [id, report]);
  return <CertificateFace model={model} variant="LARGE" onReady={onReady} />;
});
