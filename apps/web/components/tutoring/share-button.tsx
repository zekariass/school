"use client";

import { CheckIcon, Share2Icon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useState } from "react";
import { Button } from "@/components/ui/button";

/**
 * "Share": copies the address of the tutor's profile (this site, the language and the tutor's id: built here, never read from the
 * page, so nothing a person typed can be in it) to the clipboard. The result is said in words (a polite status), never a toast.
 */
export function ShareButton({ tutorId }: { tutorId: string }) {
  const t = useTranslations("tutoring.share");
  const locale = useLocale();
  const [state, setState] = useState<"idle" | "copied" | "failed">("idle");
  return (
    <span className="inline-flex flex-col items-start gap-1">
      <Button
        type="button"
        variant="outline"
        className="min-h-11"
        onClick={async () => {
          try {
            await navigator.clipboard.writeText(`${window.location.origin}/${locale}/tutor-directory/${tutorId}`);
            setState("copied");
          } catch {
            setState("failed");
          }
        }}
      >
        {state === "copied" ? <CheckIcon aria-hidden /> : <Share2Icon aria-hidden />}
        {t("label")}
      </Button>
      <span role="status" className="text-xs text-muted-foreground">
        {state === "copied" ? t("copied") : state === "failed" ? t("failed") : ""}
      </span>
    </span>
  );
}
