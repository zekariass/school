/**
 * Query keys of machine translation. Only a school's translation capabilities are a query (provider name, languages, switches:
 * no personal data); a translated text is never a query, it lives in the state of the component that asked for it. The root
 * is still kept out of the persisted cache, so nothing of translation ever reaches the disk.
 */
export const TRANSLATION_ROOT = 'translation';

export const translationCapabilitiesKey = (schoolId: string) => [TRANSLATION_ROOT, 'capabilities', schoolId] as const;

export function isPersistableTranslationQuery(queryKey: readonly unknown[]): boolean {
  return queryKey[0] !== TRANSLATION_ROOT;
}

/** The capabilities stay fresh five minutes and in memory ten. */
export const TRANSLATION_CAPABILITIES_STALE_MS = 5 * 60_000;
export const TRANSLATION_CAPABILITIES_GC_MS = 10 * 60_000;
