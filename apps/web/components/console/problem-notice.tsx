"use client";

import { useTranslations } from "next-intl";
import { Notice } from "@/components/ui/notice";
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
    <Notice tone="danger" role="alert">
      {errorMessage(error, fallback)}
      {wait ? ` ${t("retryAfter", { seconds: wait })}` : ""}
    </Notice>
  );
}
