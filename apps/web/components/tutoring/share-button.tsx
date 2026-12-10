"use client";

import { CheckIcon, Share2Icon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { Button } from "@/components/ui/button";

/**
 * "Share": copies the address of this page to the clipboard. The address of a tutor's profile holds nothing but the tutor's id,
 * so nothing private is copied. The result is said in words (a polite status), never a toast.
 */
export function ShareButton() {
  const t = useTranslations("tutoring.share");
  const [state, setState] = useState<"idle" | "copied" | "failed">("idle");
  return (
    <span className="inline-flex flex-col items-start gap-1">
      <Button
        type="button"
        variant="outline"
        className="min-h-11"
        onClick={async () => {
          try {
            await navigator.clipboard.writeText(window.location.href);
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
