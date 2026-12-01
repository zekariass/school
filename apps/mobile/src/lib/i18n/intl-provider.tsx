import { useMemo, type ReactNode } from 'react';
import { IntlProvider, type IntlError } from 'use-intl';

import { messages } from '@school/i18n';

import { usePreferences } from '@/lib/preferences/preferences-provider';

import { catalogWithFallback, messageFallback, type MessageTree } from './catalog';

/** A message that cannot be shown is a developer's problem: loud in development, silent (and empty, never a key) in a release. */
function onError(error: IntlError) {
  if (__DEV__) console.warn('[i18n]', error.code, error.message);
}

/**
 * ICU message catalogs from @school/i18n through use-intl (the engine behind next-intl on the web). A language that is only partly
 * translated falls back to English message by message (`catalogWithFallback`), never to the key.
 */
export function AppIntlProvider({ children }: { children: ReactNode }) {
  const { locale } = usePreferences();
  const catalog = useMemo(() => catalogWithFallback(locale, messages.en, messages as unknown as Record<string, MessageTree>), [locale]);
  return (
    <IntlProvider locale={locale} messages={catalog} onError={onError} getMessageFallback={messageFallback}>
      {children}
    </IntlProvider>
  );
}
