"use client";

import { useTranslations } from "next-intl";
import type { SearchOrdering } from "@/lib/tutor-directory/types";
import { knownFactors } from "@/lib/tutor-directory/view";

/**
 * How the results are ordered, as one compact line: the factors the API answered with, in its order, then (when the API says
 * nobody can pay for placement) that sentence. The factors stay visible: the order is never hidden behind a button.
 */
export function OrderingNote({ ordering }: { ordering: SearchOrdering | undefined }) {
  const t = useTranslations("tutorDirectory.ordering");
  const factors = knownFactors(ordering);
  if (factors.length === 0) return null;
  return (
    <div className="rounded-xl border bg-muted/40 px-3 py-2 text-sm" data-testid="directory-ordering">
      <span className="font-semibold">{t("title")}: </span>
      <ol className="inline">
        {factors.map((factor, index) => (
          <li key={factor} className="inline">
            {index > 0 ? <span aria-hidden> · </span> : null}
            {t(`factor.${factor}`)}
          </li>
        ))}
      </ol>
      {ordering?.paidPlacement === false ? <span className="font-medium"> — {t("noPaidPlacement")}</span> : null}
    </div>
  );
}
