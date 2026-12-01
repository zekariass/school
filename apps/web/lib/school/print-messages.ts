"use client";

import { useLocale, useMessages } from "next-intl";
import { useEffect, useState } from "react";
import type { Messages } from "@school/i18n";
import type { Locale } from "@school/i18n/locales";

/**
 * The catalog of the language a printed sheet is written in (a school may print in another language than the one the
 * screen uses). The page already holds the screen's language; any other catalog is loaded on request, so the print
 * screens no longer carry every language in their code (about 250 KB compressed). While it loads, the screen's
 * language is shown, never a key.
 */
export function usePrintMessages(language: Locale): Messages {
  const locale = useLocale();
  const own = useMessages() as unknown as Messages;
  const [loaded, setLoaded] = useState<Partial<Record<Locale, Messages>>>({});

  useEffect(() => {
    if (language === locale || loaded[language]) return;
    let live = true;
    void import(`@school/i18n/messages/${language}.json`).then((module: { default: Messages }) => {
      if (live) setLoaded((previous) => ({ ...previous, [language]: module.default }));
    });
    return () => {
      live = false;
    };
  }, [language, locale, loaded]);

  return language === locale ? own : (loaded[language] ?? own);
}
