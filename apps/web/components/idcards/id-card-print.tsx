"use client";

import { useMutation, useQuery } from "@tanstack/react-query";
import { ArrowLeftIcon, CheckCircle2Icon, PrinterIcon, RefreshCwIcon, TriangleAlertIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { useFormatDate } from "@/components/calendar-preference";
import { useSchool } from "@/components/school/school-context";
import { Button } from "@/components/ui/button";
import { Card, CardContent } from "@/components/ui/card";
import { Link } from "@/i18n/navigation";
import { blankCells, paginateCards } from "@/lib/attendance/cards";
import { CARDS_PER_PAGE, idCardsPath, printableSheet, printedIds } from "@/lib/idcards/cards";
import { fetchLogoId, ik, IDCARDS_GC_MS, markPrinted } from "@/lib/idcards/queries";
import { fallbackLayout, readLayout } from "@/lib/idcards/template";
import { errorMessage } from "@/lib/console/errors";
import { IdCardFace } from "./id-card-face";
import { useIssuedIdCards } from "./issued-id-cards-context";
import { useTemplates } from "./use-idcards";

/**
 * The print page of ID cards: ten ID-1 cards (85.6 x 54 mm) to an A4 page, laid out from each card's template. It renders
 * only from the in-memory sheet (`IssuedIdCardsProvider`): after a reload, or when the person leaves the page, the cards and
 * their QR codes are gone by design. After printing, the cards are reported to the API as printed (ids only).
 */
export function IdCardPrint() {
  const t = useTranslations("school.idcards.print");
  const { school } = useSchool();
  const { sheet: held } = useIssuedIdCards();
  const formatDate = useFormatDate();
  const sheet = printableSheet(held);
  const templates = useTemplates({ enabled: sheet !== null });
  // The school's logo, for the templates that show it. Optional: a card prints without it when the summary cannot be read.
  const logo = useQuery({ queryKey: ik.logo(school.id), queryFn: () => fetchLogoId(school.slug), enabled: sheet !== null, gcTime: IDCARDS_GC_MS, retry: false });
  const [marked, setMarked] = useState(false);
  const mark = useMutation({
    gcTime: 0,
    mutationFn: () => markPrinted(school.id, sheet ? printedIds(sheet) : []),
    onSuccess: () => setMarked(true),
  });

  if (!sheet) {
    return (
      <Card className="max-w-lg">
        <CardContent className="flex flex-col items-center gap-4 py-12 text-center">
          <span className="grid size-14 place-items-center rounded-2xl bg-muted text-muted-foreground">
            <RefreshCwIcon className="size-7" aria-hidden />
          </span>
          <h1 className="text-xl font-bold">{t("lostTitle")}</h1>
          <p className="max-w-sm text-muted-foreground">{t("lostBody")}</p>
          <Button asChild>
            <Link href={idCardsPath(school.slug)}>{t("goBack")}</Link>
          </Button>
        </CardContent>
      </Card>
    );
  }

  const pages = paginateCards(sheet.entries, CARDS_PER_PAGE);
  const byTemplate = new Map((templates.data ?? []).map((tpl) => [tpl.id, tpl]));

  function print() {
    window.print();
    if (!marked && !mark.isPending) mark.mutate();
  }

  return (
    <div className="flex max-w-[210mm] flex-col gap-4 print:max-w-none print:gap-0">
      {/* A4, small margins; the workspace chrome is hidden in print by the shell */}
      <style>{`@page { size: A4; margin: 8mm; } @media print { html, body { background: #fff !important; } }`}</style>

      <div className="flex flex-col gap-4 print:hidden">
        <Link href={sheet.backPath} className="inline-flex min-h-11 items-center gap-2 self-start text-sm font-semibold text-primary hover:underline">
          <ArrowLeftIcon className="size-4 rtl:rotate-180" aria-hidden />
          {t("back")}
        </Link>
        <div className="flex flex-wrap items-end justify-between gap-3">
          <div>
            <h1 className="text-2xl font-bold">{t("heading", { title: sheet.title })}</h1>
            <p className="text-muted-foreground">{t("summary", { count: sheet.entries.length, pages: pages.length })}</p>
            {sheet.skipped > 0 ? <p className="text-sm text-muted-foreground">{t("skipped", { count: sheet.skipped })}</p> : null}
          </div>
          <div className="flex flex-wrap items-end gap-3">
            <Button size="lg" onClick={print} disabled={mark.isPending} data-testid="idcards-print">
              <PrinterIcon className="size-4" aria-hidden />
              {t("print")}
            </Button>
            <Button size="lg" variant="outline" asChild>
              <Link href={sheet.backPath}>{t("done")}</Link>
            </Button>
          </div>
        </div>
        {marked ? (
          <p role="status" className="flex items-center gap-2 rounded-xl bg-meadow-100 p-3 text-sm font-medium text-meadow-800 dark:bg-meadow-900/60 dark:text-meadow-200" data-testid="idcards-marked">
            <CheckCircle2Icon className="size-4 shrink-0" aria-hidden />
            {t("marked")}
          </p>
        ) : null}
        {mark.isError ? (
          <p role="alert" className="rounded-xl bg-destructive/10 p-3 text-sm font-medium text-destructive">
            {errorMessage(mark.error, t("markFailed"))}
          </p>
        ) : null}
        <p role="note" className="flex items-start gap-2 rounded-xl bg-warning/15 p-3 text-sm font-medium">
          <TriangleAlertIcon className="mt-0.5 size-4 shrink-0" aria-hidden />
          {t("warning")}
        </p>
      </div>

      <div data-testid="idcard-pages" className="flex flex-col gap-6 print:gap-0">
        {pages.map((page, pageIndex) => {
          const blanks = pageIndex === pages.length - 1 ? blankCells(sheet.entries.length, CARDS_PER_PAGE) : 0;
          return (
            <section
              key={pageIndex}
              aria-label={t("page", { number: pageIndex + 1 })}
              className="grid w-fit grid-cols-[repeat(2,85.6mm)] justify-center bg-white text-black print:break-after-page [&:last-child]:print:break-after-auto"
              style={{ gridAutoRows: "54mm" }}
            >
              {page.map((entry) => {
                const template = byTemplate.get(entry.card.templateId);
                const layout = template ? readLayout(template.layout, entry.card.subjectType) : fallbackLayout(entry.card.subjectType);
                return (
                  <IdCardFace
                    key={entry.card.id}
                    card={entry.card}
                    layout={layout}
                    showsPhoto={template?.showsPhoto ?? true}
                    qrPayload={entry.qrPayload}
                    logoMediaId={logo.data ?? null}
                    validUntil={entry.card.validUntil ? formatDate(entry.card.validUntil) : ""}
                  />
                );
              })}
              {Array.from({ length: blanks }, (_, i) => (
                <div key={`blank-${i}`} aria-hidden className="border border-dashed border-neutral-300" />
              ))}
            </section>
          );
        })}
      </div>
    </div>
  );
}
