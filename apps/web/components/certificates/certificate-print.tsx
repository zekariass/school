"use client";

import { keepPreviousData, useQuery } from "@tanstack/react-query";
import { ArrowLeftIcon, AwardIcon, Loader2Icon, PrinterIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useCallback, useMemo, useState } from "react";
import { printPageCss } from "@school/certificates";
import { ErrorNotice, LoadingRows } from "@/components/console/states";
import { Button } from "@/components/ui/button";
import { useRouter } from "@/i18n/navigation";
import { ApiRequestError } from "@/lib/api-error";
import { ck, CERT_GC_MS, fetchCertificate } from "@/lib/certificates/queries";
import { modelOf } from "@/lib/certificates/texts";
import { errorMessage } from "@/lib/console/errors";
import { CertificateFace, CertificateStyles } from "./certificate-face";
import { CertificateLanguageField } from "./language-field";
import { FIT_PRINT_CSS, ScaledSheet } from "./scaled-sheet";
import { useCertificateTexts } from "./texts-provider";
import { usePrintGate } from "./use-print-gate";
import { mayRetry } from "@/lib/certificates/retry";

/**
 * One earned badge's certificate, ready to print (docs/Certificate_Rules.md C6). For staff, students and guardians alike: the
 * API decides who may open it (404 and 403 are shown as what they are). The sheet is drawn from the API's answer in the
 * certificate's own language (the picker offers the school's), the date in the school's zone and calendar. "Print" is offered
 * once every picture of the sheet has loaded; the browser's print dialog also saves a PDF. Names live in TanStack memory only.
 */
export function CertificatePrint({ schoolId, studentId, badgeId }: { schoolId: string; studentId: string; badgeId: string }) {
  const t = useTranslations("school.certificates.print");
  const router = useRouter();
  const texts = useCertificateTexts();
  // The language of this print: nothing until the person picks one (the API then chooses), never in the address.
  const [language, setLanguage] = useState<string | undefined>(undefined);
  const [picturesReady, setPicturesReady] = useState(false);
  const certificate = useQuery({
    queryKey: ck.view(schoolId, studentId, badgeId, language),
    queryFn: () => fetchCertificate(schoolId, studentId, badgeId, language),
    gcTime: CERT_GC_MS,
    placeholderData: keepPreviousData,
    staleTime: 60_000,
  });
  const view = certificate.data;
  const model = useMemo(() => (view ? modelOf(view, texts) : null), [view, texts]);
  const onReady = useCallback((ready: boolean) => setPicturesReady(ready), []);
  const canPrint = usePrintGate(picturesReady, model !== null && !certificate.isPlaceholderData);

  if (certificate.isPending) return <LoadingRows rows={4} />;
  if (certificate.isError && !view) {
    const notFound = certificate.error instanceof ApiRequestError && certificate.error.status === 404;
    return (
      <div className="flex flex-col gap-4">
        <BackButton onClick={() => router.back()} />
        <ErrorNotice message={notFound ? t("notFound") : errorMessage(certificate.error, t("loadFailed"))} onRetry={mayRetry(certificate.error) ? () => void certificate.refetch() : undefined} />
      </div>
    );
  }
  if (!view || !model) return null;

  return (
    <div className="mx-auto flex w-full max-w-6xl flex-col gap-4 print:max-w-none print:gap-0">
      <CertificateStyles extraCss={`${printPageCss(model.page)}${FIT_PRINT_CSS}`} />
      <div className="flex flex-col gap-4 print:hidden">
        <BackButton onClick={() => router.back()} />
        <div className="flex flex-wrap items-end justify-between gap-3">
          <div className="flex min-w-0 items-start gap-3">
            <span aria-hidden className="grid size-11 shrink-0 place-items-center rounded-2xl bg-accent text-accent-foreground">
              <AwardIcon className="size-5 text-primary" />
            </span>
            <div className="min-w-0">
              <h1 className="text-2xl font-bold">{t("title")}</h1>
              <p className="text-muted-foreground">{t("intro")}</p>
            </div>
          </div>
          <div className="flex flex-wrap items-end gap-3">
            {view.languages.length > 1 ? (
              <CertificateLanguageField languages={view.languages} value={view.language} onChange={setLanguage} disabled={certificate.isFetching} className="min-w-44" />
            ) : null}
            <Button size="lg" onClick={() => window.print()} disabled={!canPrint} data-testid="certificate-print">
              {canPrint ? <PrinterIcon aria-hidden /> : <Loader2Icon className="animate-spin motion-reduce:animate-none" aria-hidden />}
              {canPrint ? t("print") : t("preparing")}
            </Button>
          </div>
        </div>
        {certificate.isError ? <ErrorNotice message={errorMessage(certificate.error, t("loadFailed"))} onRetry={mayRetry(certificate.error) ? () => void certificate.refetch() : undefined} /> : null}
        <p className="text-sm text-muted-foreground">{t("tip", { size: t(`size.${model.page.pageSize}`), orientation: t(`orientation.${model.page.orientation}`) })}</p>
      </div>
      <ScaledSheet page={model.page}>
        <CertificateFace model={model} variant="LARGE" onReady={onReady} testId="certificate-sheet" />
      </ScaledSheet>
    </div>
  );
}

function BackButton({ onClick }: { onClick: () => void }) {
  const t = useTranslations("school.certificates.print");
  return (
    <Button variant="ghost" className="self-start print:hidden" onClick={onClick}>
      <ArrowLeftIcon className="rtl:rotate-180" aria-hidden />
      {t("back")}
    </Button>
  );
}
