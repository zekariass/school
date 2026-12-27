import {
  buildCertificate,
  type CertificateDefaults,
  type CertificateInput,
  type CertificateModel,
} from "@school/certificates";
import { formatAwardDate } from "./date";

/**
 * The sentences a certificate uses where the school wrote none. They belong to the **certificate's** language (the one the
 * person prints in), never to the language of the screen: a school that prints in Amharic from an English screen gets Amharic
 * sentences. The table is built on the server from the catalogs (`lib/server/certificate-texts.ts`), so this module and the
 * browser never import a whole catalog.
 */
export interface CertificateTextSet extends CertificateDefaults {
  /** "Awarded on {date}": the one placeholder is replaced by `dateLine`. */
  awardedOn: string;
  /** A made-up student's name in the language, for the editor's preview (never a real person). */
  sampleName: string;
}

export interface CertificateTextTable {
  /** Used for a language the table does not have (English). */
  fallback: string;
  byLanguage: Readonly<Record<string, CertificateTextSet>>;
}

/** The sentences of a language: its own set, else the one of its base language ("am-ET" to "am"), else the fallback's. */
export function textSetFor(table: CertificateTextTable, language: string): CertificateTextSet {
  const code = language.trim().toLowerCase();
  const base = code.split(/[-_]/)[0] ?? "";
  return table.byLanguage[code] ?? table.byLanguage[base] ?? table.byLanguage[table.fallback] ?? FALLBACK_SET;
}

/** Used only when a table is empty (a test, or a failed build of the table): the model never shows a key. */
const FALLBACK_SET: CertificateTextSet = {
  headline: "Certificate of Achievement",
  presented: "This certificate is proudly presented to",
  earned: "for earning the badge",
  awardedOn: "Awarded on {date}",
  sampleName: "Student Name",
};

/** "Awarded on {date}" with the date put in. */
export function awardedOnLine(template: string, date: string): string {
  return template.includes("{date}") ? template.replace("{date}", date) : `${template} ${date}`.trim();
}

/** What `buildCertificate` takes: the API's `CertificateView` (or a sample of it). */
export interface CertificateViewLike extends CertificateInput {
  awardedAt: string;
  school: CertificateInput["school"] & { timeZone: string; calendarCode: string };
}

/**
 * Everything the face draws, decided: the texts come from the certificate's language, the date is the school's (its zone and
 * calendar), formatted in the certificate's language. Pure: the same view draws the same page on every device.
 */
export function modelOf(view: CertificateViewLike, table: CertificateTextTable): CertificateModel {
  const set = textSetFor(table, view.language);
  const date = formatAwardDate(view.awardedAt, { language: view.language, timeZone: view.school.timeZone, calendarCode: view.school.calendarCode });
  return buildCertificate(view, {
    defaults: { headline: set.headline, presented: set.presented, earned: set.earned },
    dateLine: date ? awardedOnLine(set.awardedOn, date) : null,
  });
}
