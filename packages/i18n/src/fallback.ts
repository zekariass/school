/**
 * English fallback for catalogs (M14b): a key a language does not have yet shows the English text, never the key.
 * Pure and framework-free (web and phone). The catalog test still requires identical keys, so this is the safety
 * net for the day a reviewed catalog is shorter than English (Afaan Oromo, Tigrinya, Somali are added key by key).
 */

export type MessageTree = { [key: string]: string | MessageTree };

function isTree(value: unknown): value is MessageTree {
  return typeof value === 'object' && value !== null && !Array.isArray(value);
}

/**
 * `base` with every message of `override` laid over it. An empty or missing message in `override` keeps the base text;
 * a branch that is a message in one catalog and a group in the other keeps the base shape. Neither input is changed.
 */
export function overlayMessages<T extends MessageTree>(base: T, override: MessageTree | undefined): T {
  if (!override) return base;
  const out: MessageTree = {};
  for (const [key, baseValue] of Object.entries(base)) {
    const value = override[key];
    if (isTree(baseValue)) out[key] = overlayMessages(baseValue, isTree(value) ? value : undefined);
    else out[key] = typeof value === 'string' && value.trim() !== '' ? value : baseValue;
  }
  return out as T;
}

/** The catalog without the named top-level namespaces. */
export function withoutNamespaces<T extends MessageTree>(catalog: T, omit: readonly string[]): T {
  const out: MessageTree = {};
  for (const [key, value] of Object.entries(catalog)) if (!omit.includes(key)) out[key] = value;
  return out as T;
}

/**
 * What to show for a message that no catalog (not even English) has: nothing in production, so a person never reads
 * a key such as `school.feed.title`; the key in development and tests, so the gap is seen.
 */
export function missingMessageText(path: string, development: boolean): string {
  return development ? path : '';
}

/** Namespaces that only the phone uses: the web never sends them to a browser. */
export const PHONE_ONLY_NAMESPACES = ['mobile'] as const;
