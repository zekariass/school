"use client";

import { useTranslations } from "next-intl";
import type { Contribution } from "@/lib/assignments/types";

/** Who did what on a group's shared work, exactly as the API sent it (teachers and the group's own students). */
export function Contributions({ items, format }: { items: readonly Contribution[] | undefined; format: (instant: string) => string }) {
  const t = useTranslations("school.assignments.contributions");
  if (!items || items.length === 0) return null;
  return (
    <details className="text-sm">
      <summary className="min-h-11 cursor-pointer py-3 font-medium">{t("title")}</summary>
      <ul className="flex flex-col gap-1" data-testid="assignment-contributions">
        {items.map((c, i) => (
          <li key={`${c.version}-${i}`} className="text-muted-foreground">
            {t(c.action, { name: c.displayName ?? t("someone"), when: format(c.at) })}
          </li>
        ))}
      </ul>
    </details>
  );
}
