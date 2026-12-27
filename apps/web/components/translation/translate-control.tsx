"use client";

import { GlobeIcon, Loader2Icon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { languageLabel } from "@school/i18n/locales";
import { Button } from "@/components/ui/button";
import { DropdownMenu, DropdownMenuContent, DropdownMenuItem, DropdownMenuLabel, DropdownMenuTrigger } from "@/components/ui/dropdown-menu";
import { failureOf, labelOf } from "@/lib/translation/logic";
import { cn } from "@/lib/utils";
import type { ContentTranslation } from "./use-content-translation";

export type TranslateTone = "default" | "inverse";

/**
 * The "Translate" line under a text: the button (straight into the reader's default language when only one is offered,
 * a small language menu otherwise), the loading state, the label of a translation with "Show original" / "Show
 * translation", and a failure in the API's words. Renders nothing when the school offers no translation here.
 */
export function TranslateControl({
  translation,
  caution = false,
  tone = "default",
  className,
}: {
  translation: ContentTranslation;
  /** Add the reminder that machine translations can be wrong (longer texts: announcements, events, assignments). */
  caution?: boolean;
  /** `inverse` for text on a dark surface (the story viewer). */
  tone?: TranslateTone;
  className?: string;
}) {
  const t = useTranslations("translation");
  const locale = useLocale();
  const { shown, targets, last, pending, error } = translation;
  if (targets.length === 0) return null;

  const label = shown ? labelOf(shown, translation.provider) : null;
  const labelText = !label
    ? null
    : label.kind === "human"
      ? t("humanLabel")
      : label.kind === "from"
        ? t("labelFrom", { language: languageLabel(label.sourceLanguage, locale), provider: t(`providers.${label.provider}`) })
        : t("label", { provider: t(`providers.${label.provider}`) });
  const failure = error ? failureOf(error) : null;
  const inverse = tone === "inverse";
  const buttonClass = cn(
    "-ms-2 min-h-9 px-2 text-sm",
    inverse && "text-background hover:bg-background/20 hover:text-background",
  );

  return (
    <div className={cn("flex flex-col items-start gap-0.5 text-xs", inverse ? "text-background/85" : "text-muted-foreground", className)} data-testid="translate-control">
      <span aria-live="polite" data-testid="translation-label">
        {labelText}
      </span>
      {shown && caution && shown.machineTranslated ? <span data-testid="translation-caution">{t("caution")}</span> : null}
      <div className="flex flex-wrap items-center gap-x-2">
        {shown ? (
          <Button type="button" variant="ghost" size="sm" className={buttonClass} onClick={translation.showOriginal} data-testid="translation-original">
            {t("showOriginal")}
          </Button>
        ) : last ? (
          <Button type="button" variant="ghost" size="sm" className={buttonClass} onClick={translation.showTranslation} data-testid="translation-again">
            <GlobeIcon aria-hidden />
            {t("showTranslation")}
          </Button>
        ) : targets.length === 1 ? (
          <Button
            type="button"
            variant="ghost"
            size="sm"
            className={buttonClass}
            aria-label={t("buttonAria")}
            disabled={pending}
            onClick={() => translation.request(targets[0]!)}
            data-testid="translate-button"
          >
            <GlobeIcon aria-hidden />
            {t("button")}
          </Button>
        ) : (
          <DropdownMenu>
            <DropdownMenuTrigger asChild>
              <Button type="button" variant="ghost" size="sm" className={buttonClass} aria-label={t("buttonAria")} disabled={pending} data-testid="translate-button">
                <GlobeIcon aria-hidden />
                {t("button")}
              </Button>
            </DropdownMenuTrigger>
            <DropdownMenuContent align="start" className="min-w-44">
              <DropdownMenuLabel className="text-xs text-muted-foreground">{t("menuLabel")}</DropdownMenuLabel>
              {targets.map((code) => (
                <DropdownMenuItem key={code} onSelect={() => translation.request(code)} data-testid={`translate-into-${code}`}>
                  {languageLabel(code, locale)}
                </DropdownMenuItem>
              ))}
            </DropdownMenuContent>
          </DropdownMenu>
        )}
        {pending ? (
          <span role="status" className="inline-flex items-center gap-1" data-testid="translation-loading">
            <Loader2Icon className="size-3.5 motion-safe:animate-spin" aria-hidden />
            {t("loading")}
          </span>
        ) : null}
      </div>
      {failure ? (
        <p role="alert" className={cn("text-xs font-medium", inverse ? "text-background" : "text-destructive")} data-testid="translation-error">
          {failure.detail ?? t("failed")}
          {failure.retryAfter !== null ? ` ${t("retryAfter", { seconds: failure.retryAfter })}` : null}
        </p>
      ) : null}
    </div>
  );
}

/**
 * Wraps the text (original or translation) so that switching between them fades in, only where motion is welcome; the
 * first paint of a list does not animate.
 */
export function TranslationFade({ translation, className, children }: { translation: ContentTranslation; className?: string; children: React.ReactNode }) {
  return (
    <div key={translation.viewKey} className={cn(translation.switched && "motion-safe:animate-in motion-safe:fade-in-0 motion-safe:duration-300", className)}>
      {children}
    </div>
  );
}
