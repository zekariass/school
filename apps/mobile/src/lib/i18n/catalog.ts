/**
 * Message catalogs with an English fallback (M14c). A language that is only partly translated (Afaan Oromo, Tigrinya and Somali
 * will start that way) must show English for what is missing, never the key (a dotted path such as the one the code asks for): the catalog handed to
 * use-intl is the English one with the language's own messages laid over it. Pure (no React Native), tested.
 */

export type MessageTree = { [key: string]: string | MessageTree };

function isTree(value: unknown): value is MessageTree {
  return typeof value === 'object' && value !== null && !Array.isArray(value);
}

/** `base` with every message of `overlay` on top, branch by branch; neither argument is changed. */
export function overlayMessages(base: MessageTree, overlay: MessageTree | undefined): MessageTree {
  const merged: MessageTree = { ...base };
  if (!overlay) return merged;
  for (const [key, value] of Object.entries(overlay)) {
    const existing = merged[key];
    if (typeof value === 'string') {
      // An empty string is "not translated yet" (some translation tools export it that way): English stays.
      if (value.trim() !== '') merged[key] = value;
    } else if (isTree(value)) {
      merged[key] = overlayMessages(isTree(existing) ? existing : {}, value);
    }
  }
  return merged;
}

const cache = new Map<string, MessageTree>();

/** The catalog to give use-intl: English, overlaid with `locale`'s own messages. Built once per language. */
export function catalogWithFallback<T extends MessageTree>(locale: string, english: T, catalogs: Record<string, MessageTree | undefined>): T {
  const cached = cache.get(locale);
  if (cached) return cached as T;
  const merged = overlayMessages(english, locale === 'en' ? undefined : catalogs[locale]);
  cache.set(locale, merged);
  return merged as T;
}

/** Keys (dot paths) of English that `catalog` does not translate: what a translator still has to do. */
export function missingKeys(english: MessageTree, catalog: MessageTree, path = ''): string[] {
  return Object.entries(english).flatMap(([key, value]) => {
    const here = `${path}${key}`;
    const other = catalog[key];
    if (typeof value === 'string') return typeof other === 'string' && other.trim() !== '' ? [] : [here];
    return missingKeys(value, isTree(other) ? other : {}, `${here}.`);
  });
}

/**
 * What a message that cannot be shown renders as: nothing. The key is for developers (`onError` logs it in development), a
 * person must never be shown a dotted key path. English is already merged in, so this is only reached by a key that
 * English lacks too, or an ICU message that fails to format.
 */
export function messageFallback(): string {
  return '';
}
