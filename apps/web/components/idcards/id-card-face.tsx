"use client";

import { UserRoundIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { MediaImage } from "@/components/media/media-image";
import { QrCode } from "@/components/school/qr-code";
import { ACCENT_CLASSES, showsField, type Layout } from "@/lib/idcards/template";
import type { IdCard } from "@/lib/idcards/cards";
import { cn } from "@/lib/utils";

/**
 * One ID card as it is printed: 85.6 x 54 mm (ID-1), the school's name (and logo when the template shows it) on a band in the
 * template's accent (a theme token), the photo, the fields the template chooses and, when the card has one, the QR. The QR
 * is drawn in the browser from the token that the API showed once; the student number is text, never encoded in the QR.
 * Photos are small renditions (`SMALL`), loaded at once so a printed page is never blank.
 */
export function IdCardFace({
  card,
  layout,
  showsPhoto,
  qrPayload,
  logoMediaId,
  validUntil,
  testId = "id-card",
}: {
  card: IdCard;
  layout: Layout;
  showsPhoto: boolean;
  /** The bare token of the QR, in memory only; null for a card that shows none. */
  qrPayload: string | null;
  logoMediaId?: string | null;
  /** The end date already formatted for the school's calendar. */
  validUntil: string;
  testId?: string;
}) {
  const t = useTranslations("school.idcards.face");
  const tField = useTranslations("school.idcards.field");
  const rows: { key: string; label: string; value: string }[] = [];
  const add = (field: Parameters<typeof showsField>[1], label: string, value: string | undefined | null) => {
    if (showsField(layout, field) && value) rows.push({ key: field, label, value });
  };
  add("CLASS", tField("CLASS"), card.classNames.join(", "));
  add("STUDENT_NUMBER", tField("STUDENT_NUMBER"), card.studentNumber);
  add("JOB_TITLE", tField("JOB_TITLE"), card.jobTitle);
  add("CARD_NO", tField("CARD_NO"), card.cardNo);
  add("VALID_UNTIL", tField("VALID_UNTIL"), card.validUntil ? validUntil : null);

  return (
    <article
      className="flex h-[54mm] w-[85.6mm] break-inside-avoid flex-col overflow-hidden rounded-[3mm] border border-neutral-400 bg-white text-black [-webkit-print-color-adjust:exact] [print-color-adjust:exact]"
      data-testid={testId}
      data-state={card.state}
    >
      <header className={cn("flex h-[9mm] shrink-0 items-center gap-[2mm] px-[3mm]", ACCENT_CLASSES[layout.accent])}>
        {layout.showLogo && logoMediaId ? (
          <MediaImage mediaId={logoMediaId} variant="THUMB" alt="" width={24} height={24} eager className="size-[6mm] shrink-0 rounded-sm object-contain" />
        ) : null}
        {showsField(layout, "SCHOOL_NAME") ? <p className="min-w-0 truncate text-[8pt] leading-tight font-bold">{card.schoolName}</p> : null}
      </header>
      <div className="flex min-h-0 flex-1 gap-[3mm] p-[3mm]">
        {showsPhoto ? (
          <div className="h-[28mm] w-[22mm] shrink-0 overflow-hidden rounded-[1.5mm] bg-neutral-200" data-testid={`${testId}-photo`}>
            <MediaImage
              mediaId={card.photoMediaId}
              variant="SMALL"
              alt={t("photoAlt", { name: card.displayName })}
              width={84}
              height={106}
              eager
              className="h-full w-full object-cover"
              fallback={
                <span aria-hidden className="grid h-full w-full place-items-center text-neutral-500">
                  <UserRoundIcon className="size-[10mm]" />
                </span>
              }
            />
          </div>
        ) : null}
        <div className="flex min-w-0 flex-1 flex-col justify-between gap-[1mm]">
          {showsField(layout, "NAME") ? <p className="text-[11pt] leading-tight font-bold break-words">{card.displayName}</p> : null}
          <dl className="flex flex-col gap-[0.5mm] text-[7pt] leading-tight">
            {rows.map((row) => (
              <div key={row.key} className="flex gap-[1.5mm]">
                <dt className="shrink-0 text-neutral-600">{row.label}</dt>
                <dd className="min-w-0 font-semibold break-words">{row.value}</dd>
              </div>
            ))}
          </dl>
        </div>
        {qrPayload ? (
          <div className="flex w-[19mm] shrink-0 flex-col items-center justify-end gap-[0.5mm]">
            <QrCode value={qrPayload} size="fluid" label={t("qrLabel", { name: card.displayName })} />
            <span className="text-center text-[5pt] leading-tight text-neutral-600">{t("qrCaption")}</span>
          </div>
        ) : null}
      </div>
    </article>
  );
}
