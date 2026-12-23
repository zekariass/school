import { catalogFor, SUPPORTED_LOCALES } from "@school/i18n";
import type { CertificateTextTable } from "./texts";

/**
 * Builds the table of default sentences from the catalogs. It imports both catalogs, so only the server (and tests) may
 * import this file: `lib/server/certificate-texts.ts` is the one place, and the browser gets the small result as a prop.
 */
export function buildCertificateTextTable(): CertificateTextTable {
  const byLanguage: CertificateTextTable["byLanguage"] = Object.fromEntries(
    SUPPORTED_LOCALES.map((l) => {
      const catalog = catalogFor(l.code).certificates;
      const d = catalog.defaults;
      return [l.code, { headline: d.headline, presented: d.presented, earned: d.earned, awardedOn: d.awardedOn, sampleName: catalog.sample.studentName }];
    }),
  );
  return { fallback: "en", byLanguage };
}
