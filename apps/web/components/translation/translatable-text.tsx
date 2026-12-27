"use client";

import type { ReactNode } from "react";
import { cn } from "@/lib/utils";
import { TranslateControl, TranslationFade, type TranslateTone } from "./translate-control";
import { useContentTranslation, type ContentTranslationOptions } from "./use-content-translation";

/**
 * One text with its "Translate" line: `render` draws the text exactly as the area draws its original (plain text, the
 * area's own link rules), so a translation looks like the text it replaces. `lang` is the language of what is shown.
 */
export function TranslatableText({
  text,
  render,
  caution,
  tone,
  className,
  controlClassName,
  ...options
}: ContentTranslationOptions & {
  text: string;
  render: (text: string, lang: string | undefined) => ReactNode;
  caution?: boolean;
  tone?: TranslateTone;
  className?: string;
  controlClassName?: string;
}) {
  const translation = useContentTranslation(options);
  const shown = translation.shown;
  return (
    <div className={cn("flex flex-col gap-1", className)}>
      <TranslationFade translation={translation}>
        {render(shown?.body ?? text, shown ? shown.targetLanguage : (options.sourceLanguage ?? undefined))}
      </TranslationFade>
      <TranslateControl translation={translation} caution={caution} tone={tone} className={controlClassName} />
    </div>
  );
}
