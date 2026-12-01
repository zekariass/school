"use client";

import { useTranslations } from "next-intl";
import { ApiRequestError } from "@/lib/api-error";
import { errorMessage } from "@/lib/console/errors";

/**
 * A failed call shown inline: the API's own sentence (`problem.detail`, already in the person's language), and for a 429
 * the wait it asked for. Never an explanation the app invented.
 */
export function ProblemNotice({ error, fallback }: { error: unknown; fallback: string }) {
  const t = useTranslations("console");
  const wait = error instanceof ApiRequestError && error.status === 429 ? error.retryAfter : undefined;
  return (
    <p role="alert" className="rounded-xl bg-destructive/10 p-3 text-sm font-medium text-destructive">
      {errorMessage(error, fallback)}
      {wait ? ` ${t("retryAfter", { seconds: wait })}` : ""}
    </p>
  );
}
