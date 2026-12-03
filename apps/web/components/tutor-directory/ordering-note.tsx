"use client";

import { useTranslations } from "next-intl";
import type { SearchOrdering } from "@/lib/tutor-directory/types";
import { knownFactors } from "@/lib/tutor-directory/view";

/** How the results are ordered: the factors the API answered with, in its order. */
export function OrderingNote({ ordering }: { ordering: SearchOrdering | undefined }) {
  const t = useTranslations("tutorDirectory.ordering");
  const factors = knownFactors(ordering);
  if (factors.length === 0) return null;
  return (
    <div className="rounded-xl border bg-muted/40 p-3 text-sm" data-testid="directory-ordering">
      <p className="font-semibold">{t("title")}</p>
      <ol className="list-decimal ps-5">
        {factors.map((factor) => (
          <li key={factor}>{t(`factor.${factor}`)}</li>
        ))}
      </ol>
      {ordering?.paidPlacement === false ? <p className="text-muted-foreground">{t("noPaidPlacement")}</p> : null}
    </div>
  );
}
