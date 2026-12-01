"use client";

import { ArrowLeftIcon, PrinterIcon, RefreshCwIcon, TriangleAlertIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useFormatDate } from "@/components/calendar-preference";
import { QrCode } from "@/components/school/qr-code";
import { useSchool } from "@/components/school/school-context";
import { Button } from "@/components/ui/button";
import { Card, CardContent } from "@/components/ui/card";
import { Link } from "@/i18n/navigation";
import { localDateIn } from "@/lib/attendance/dates";
import { blankCells, earliestExpiry, paginateCards, printableSheet, type CardEntry } from "@/lib/attendance/cards";
import { useIssuedCards } from "./issued-cards-context";

/**
 * The printable sheet of attendance cards: ten ID-card sized cards per A4 page, each a student's name next to the QR of
 * their credential (and the school's name and the card's end date: nothing else about the student). It renders only from
 * the in-memory sheet; after a reload, or when the person leaves the page, the QR codes are gone by design.
 */
export function CardSheetPrint() {
  const t = useTranslations("school.attendanceQr.print");
  const { school } = useSchool();
  const { sheet: held } = useIssuedCards();
  const formatDate = useFormatDate();
  // A card is valid to the end of a day: it is printed as that day in the school zone, without a time of day.
  const formatExpiry = (instant: string) => formatDate(localDateIn(school.timezone, new Date(instant)));
  const sheet = printableSheet(held);

  if (!sheet) {
    return (
      <Card className="mx-auto max-w-lg">
        <CardContent className="flex flex-col items-center gap-4 py-12 text-center">
          <span className="grid size-14 place-items-center rounded-2xl bg-muted text-muted-foreground">
            <RefreshCwIcon className="size-7" aria-hidden />
          </span>
          <h1 className="text-xl font-bold">{t("lostTitle")}</h1>
          <p className="max-w-sm text-muted-foreground">{t("lostBody")}</p>
          <Button asChild>
            <Link href={`/s/${encodeURIComponent(school.slug)}/attendance`}>{t("goBack")}</Link>
          </Button>
        </CardContent>
      </Card>
    );
  }

  const pages = paginateCards(sheet.entries);
  const expiry = earliestExpiry(sheet.entries);

  return (
    <div className="mx-auto flex max-w-[210mm] flex-col gap-4 print:max-w-none print:gap-0">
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
            <p className="text-muted-foreground">
              {t("summary", { count: sheet.entries.length, pages: pages.length })}
              {expiry ? ` · ${t("validUntil", { date: formatExpiry(expiry) })}` : ""}
            </p>
            {sheet.skipped > 0 ? <p className="text-sm text-muted-foreground">{t("skipped", { count: sheet.skipped })}</p> : null}
          </div>
          <div className="flex flex-wrap items-end gap-3">
            <Button size="lg" onClick={() => window.print()} data-testid="cards-print">
              <PrinterIcon className="size-4" aria-hidden />
              {t("print")}
            </Button>
            <Button size="lg" variant="outline" asChild>
              <Link href={sheet.backPath}>{t("done")}</Link>
            </Button>
          </div>
        </div>
        <p role="note" className="flex items-start gap-2 rounded-xl bg-warning/15 p-3 text-sm font-medium">
          <TriangleAlertIcon className="mt-0.5 size-4 shrink-0" aria-hidden />
          {t("warning")}
        </p>
      </div>

      <div data-testid="card-pages" className="flex flex-col gap-6 print:gap-0">
        {pages.map((page, pageIndex) => {
          const blanks = pageIndex === pages.length - 1 ? blankCells(sheet.entries.length) : 0;
          return (
            <section
              key={pageIndex}
              aria-label={t("page", { number: pageIndex + 1 })}
              className="mx-auto grid w-fit grid-cols-[repeat(2,85.6mm)] justify-center bg-white text-black print:break-after-page [&:last-child]:print:break-after-auto"
              style={{ gridAutoRows: "54mm" }}
            >
              {page.map((entry) => (
                <Card85 key={entry.studentId} entry={entry} schoolName={school.name} expires={formatExpiry(entry.expiresAt)} />
              ))}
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

function Card85({ entry, schoolName, expires }: { entry: CardEntry; schoolName: string; expires: string }) {
  const t = useTranslations("school.attendanceQr.print");
  return (
    <article className="flex break-inside-avoid items-center gap-[3mm] border border-dashed border-neutral-400 p-[4mm]" data-testid="attendance-card">
      <div className="flex w-[38mm] shrink-0 flex-col items-center gap-[1mm]">
        <QrCode value={entry.qrPayload} size="fluid" label={t("qrLabel", { name: entry.displayName })} />
        <span className="text-center text-[6.5pt] leading-tight text-neutral-600">{t("qrCaption")}</span>
      </div>
      <div className="flex min-w-0 flex-1 flex-col justify-between gap-[2mm] self-stretch py-[1mm]">
        <p className="text-[13pt] leading-tight font-bold break-words">{entry.displayName}</p>
        <div className="flex flex-col gap-[0.5mm]">
          <p className="text-[8pt] leading-tight font-semibold">{schoolName}</p>
          <p className="text-[7pt] leading-tight text-neutral-600">{t("validUntilShort", { date: expires })}</p>
        </div>
      </div>
    </article>
  );
}
