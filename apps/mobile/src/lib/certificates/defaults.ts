import { createTranslator } from 'use-intl';

import type { CertificateDefaults } from '@school/certificates';
import { messages, type Locale } from '@school/i18n';

import { catalogWithFallback, type MessageTree } from '@/lib/i18n/catalog';

/**
 * The sentences a certificate says where the school wrote nothing, in the certificate's own language (the one chosen when
 * printing, among the school's content languages), never the app's: a school that prints in Amharic gets the Amharic headline
 * on an English-speaking phone. A language the app has no catalog for gets English (`catalogWithFallback` lays English under
 * every catalog, message by message), never a key.
 */

export interface CertificateWords {
  /** The language of the catalog that was used: `view.language` when the app ships it, else English. */
  catalogLanguage: string;
  defaults: CertificateDefaults;
  /** "Awarded on {date}" with the date line already formatted. */
  awardedOn: (date: string) => string;
  /** The fixed title of the printed document: never a name. */
  documentTitle: string;
}

const catalogs = messages as unknown as Record<string, MessageTree | undefined>;

/** The primary subtag in lower case: `am-ET` reads the `am` catalog. */
export function baseLanguage(language: string): string {
  return language.trim().toLowerCase().split(/[-_]/)[0] ?? '';
}

export function certificateWords(language: string): CertificateWords {
  const base = baseLanguage(language);
  const catalogLanguage = base !== 'en' && catalogs[base] ? base : 'en';
  const catalog = catalogWithFallback(catalogLanguage, messages.en as unknown as MessageTree, catalogs) as unknown as typeof messages.en;
  const own = catalog.certificates.defaults;
  const translate = createTranslator({ locale: catalogLanguage as Locale, messages: catalog });
  return {
    catalogLanguage,
    defaults: { headline: own.headline, presented: own.presented, earned: own.earned },
    awardedOn: (date) => translate('certificates.defaults.awardedOn', { date }),
    documentTitle: own.documentTitle,
  };
}
