import type { OwnKey, ScanKey } from './labels';

/**
 * What `useTranslations()` gives, as far as a result sentence needs it. (Not `ReturnType<typeof useTranslations>`: with the
 * full catalog that expands every namespace of the app, which makes the type checker crawl.)
 */
export type Translate = (key: never, values?: never) => string;

/**
 * The sentence of a result key (`mobile.attendanceQr.<key>`). The keys are the closed unions of `labels.ts`, and
 * `catalog.test.ts` proves every one of them exists in English and Amharic with the same placeholders; the cast only spares
 * the type checker from expanding a union of two dozen catalog paths at every call site.
 */
export function qrText(t: Translate, key: ScanKey | OwnKey, values?: Record<string, string | number>): string {
  return t(`mobile.attendanceQr.${key}` as never, values as never);
}
