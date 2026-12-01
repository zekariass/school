"use client";

import { InfoIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { limitNotices } from "@/lib/attendance/qr";

/**
 * The plain-language notice of the two known limits of QR check-in (D17): a rotating code can be photographed and shared,
 * and a printed card can be copied. Shown where a school switches the methods on (the settings) and on the cards pages.
 */
export function LimitsNotice({ context, methods }: { context: "settings" | "cards"; methods?: readonly string[] }) {
  const t = useTranslations("school.attendanceQr.limits");
  const limits = limitNotices(context, methods);
  return (
    <aside role="note" aria-label={t("title")} className="flex flex-col gap-2 rounded-xl border border-info/40 bg-info/10 p-3 text-sm" data-testid="limits-notice">
      <p className="flex items-center gap-2 font-semibold">
        <InfoIcon className="size-4 shrink-0 text-info" aria-hidden />
        {t("title")}
        {context === "settings" ? <span className="font-normal text-muted-foreground">{t("switchOn")}</span> : null}
      </p>
      <ul className="flex flex-col gap-2 ps-6">
        {limits.map((limit) => (
          <li key={limit} className="list-disc" data-testid={`limit-${limit}`}>
            <span className="font-semibold">{t(`${limit}.title`)}.</span> {t(`${limit}.body`)}
          </li>
        ))}
      </ul>
    </aside>
  );
}
