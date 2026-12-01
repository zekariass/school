"use client";

import { useQuery } from "@tanstack/react-query";
import { LifeBuoyIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { safetyLine } from "@school/validation/safety";
import { metaQuery } from "@/lib/meta-query";
import { modk } from "@/lib/moderation/keys";
import { fetchEmergencyInfo } from "@/lib/moderation/queries";

/**
 * "If you or someone you know is in danger": a small line on the sign-in pages, where a child who is not signed in can see it
 * (the API's emergency information is public; nothing about the person is sent). The text is the platform default country's, exactly
 * as the API wrote it; when the call fails, or the country has no text, a static translated generic sentence is shown instead (never
 * another country's text). Kept only in the in-memory query cache, never in storage.
 */
export function EmergencyLine() {
  const t = useTranslations("auth.emergency");
  const meta = useQuery(metaQuery);
  const country = meta.data?.defaultCountry;
  const info = useQuery({
    queryKey: modk.emergency(country ?? "none"),
    queryFn: () => fetchEmergencyInfo(country!),
    enabled: !!country,
    staleTime: 5 * 60_000,
    gcTime: 5 * 60_000,
    retry: false,
  });
  const line = safetyLine({
    countryPending: meta.isPending,
    country,
    infoPending: info.isPending && !!country,
    text: info.data?.text,
  });
  if (line.kind === "loading") return null;
  return (
    <aside
      className="flex w-full max-w-md items-start gap-3 rounded-2xl border bg-muted/40 p-4 text-sm"
      aria-label={t("title")}
      data-testid="sign-in-emergency"
    >
      <LifeBuoyIcon className="mt-0.5 size-5 shrink-0 text-primary" aria-hidden />
      <div className="flex flex-col gap-1">
        <p className="font-semibold">{t("title")}</p>
        <p className="whitespace-pre-wrap [overflow-wrap:anywhere]">{line.kind === "text" ? line.text : t("fallback")}</p>
      </div>
    </aside>
  );
}
