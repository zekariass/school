import { ApiRequestError } from "@/lib/api-error";

/**
 * Machine translation, the pure part (no React): which areas offer "Translate", into which languages, and which label a
 * translation gets. Everything comes from the API (`GET /schools/{id}/translation/capabilities` and each answer); nothing
 * here decides who may read what, and no language is named in code (D42).
 */

export type TranslationArea = "feed" | "messaging" | "announcements" | "calendar" | "assignments";

/** The shape of `TranslationCapabilities` (kept here so the logic does not depend on the generated types). */
export interface TranslationCapabilitiesLike {
  provider?: string | null;
  languages?: readonly string[] | null;
  defaultLanguage?: string | null;
  areas?: Partial<Record<TranslationArea, boolean>> | null;
}

/** What any translate endpoint answered, in one shape: `text` (posts, comments, messages) or `title` and `body` (items). */
export interface TranslatedContent {
  title?: string | null;
  body?: string | null;
  sourceLanguage?: string | null;
  targetLanguage: string;
  machineTranslated: boolean;
  provider?: string | null;
}

/** True only when a provider is configured and the school switched the area on (the API already combines both). */
export function areaOn(capabilities: TranslationCapabilitiesLike | null | undefined, area: TranslationArea): boolean {
  return !!capabilities && !!capabilities.provider && capabilities.areas?.[area] === true;
}

/** The base language of a tag, lower case ("am-ET" and "am" are the same language). */
function base(code: string): string {
  return code.trim().toLowerCase().split(/[-_]/)[0] ?? "";
}

export function sameLanguage(a: string | null | undefined, b: string | null | undefined): boolean {
  return !!a && !!b && base(a) === base(b);
}

/**
 * The languages "Translate" offers for one text: the school country's languages (as the API listed them) without the
 * language the text was written in, the reader's default first. Empty when the area is off or there is no provider.
 */
export function targetLanguages(
  capabilities: TranslationCapabilitiesLike | null | undefined,
  area: TranslationArea,
  sourceLanguage?: string | null,
): string[] {
  if (!areaOn(capabilities, area)) return [];
  const seen = new Set<string>();
  const out: string[] = [];
  for (const code of capabilities?.languages ?? []) {
    if (!code || sameLanguage(code, sourceLanguage) || seen.has(base(code))) continue;
    seen.add(base(code));
    out.push(code);
  }
  const first = defaultTargetOf(out, capabilities?.defaultLanguage ?? null);
  return first ? [first, ...out.filter((code) => code !== first)] : out;
}

function defaultTargetOf(choices: readonly string[], defaultLanguage: string | null): string | null {
  if (choices.length === 0) return null;
  return choices.find((code) => sameLanguage(code, defaultLanguage)) ?? choices[0] ?? null;
}

/** The language one press of "Translate" asks for: the API's default for the reader when offered, else the first offered. */
export function defaultTarget(
  capabilities: TranslationCapabilitiesLike | null | undefined,
  area: TranslationArea,
  sourceLanguage?: string | null,
): string | null {
  return targetLanguages(capabilities, area, sourceLanguage)[0] ?? null;
}

export type ProviderKey = "google" | "openai" | "other";

/** The catalog key of a provider's name (`translation.providers.<key>`): a provider the catalog does not know is "other". */
export function providerKey(provider: string | null | undefined): ProviderKey {
  const name = provider?.trim().toLowerCase();
  return name === "google" || name === "openai" ? name : "other";
}

export type TranslationLabel =
  | { kind: "human" }
  | { kind: "from"; sourceLanguage: string; provider: ProviderKey }
  | { kind: "machine"; provider: ProviderKey };

/**
 * The small line under a translation. A person's translation (`machineTranslated: false`, an announcement's) is "Translated by
 * the school"; a machine's names the provider of the answer (else the school's) and, when the API detected it, the source
 * language.
 */
export function labelOf(result: Pick<TranslatedContent, "machineTranslated" | "provider" | "sourceLanguage">, fallbackProvider?: string | null): TranslationLabel {
  if (!result.machineTranslated) return { kind: "human" };
  const provider = providerKey(result.provider ?? fallbackProvider);
  return result.sourceLanguage ? { kind: "from", sourceLanguage: result.sourceLanguage, provider } : { kind: "machine", provider };
}

/** A post, comment or message answer (`text`) as content with a body. */
export function fromTextView(view: {
  text: string;
  sourceLanguage?: string | null;
  targetLanguage: string;
  machineTranslated?: boolean | null;
  provider?: string | null;
}): TranslatedContent {
  return {
    body: view.text,
    sourceLanguage: view.sourceLanguage ?? null,
    targetLanguage: view.targetLanguage,
    // An answer of the feed endpoints may leave the flag out: those are always machine translations.
    machineTranslated: view.machineTranslated !== false,
    provider: view.provider ?? null,
  };
}

/** An item answer (`title`, `body`: stories, announcements, events, assignments) as content. */
export function fromItemView(view: {
  title?: string | null;
  body?: string | null;
  sourceLanguage?: string | null;
  targetLanguage: string;
  machineTranslated: boolean;
  provider?: string | null;
}): TranslatedContent {
  return {
    title: view.title ?? null,
    body: view.body ?? null,
    sourceLanguage: view.sourceLanguage ?? null,
    targetLanguage: view.targetLanguage,
    machineTranslated: view.machineTranslated,
    provider: view.provider ?? null,
  };
}

/** What to say about a failed translation: the API's own localized sentence and, for 429, the seconds to wait. */
export function failureOf(error: unknown): { detail: string | null; retryAfter: number | null } {
  if (!(error instanceof ApiRequestError)) return { detail: null, retryAfter: null };
  const detail = error.problem?.detail ?? error.problem?.title ?? null;
  const retryAfter = error.status === 429 && typeof error.retryAfter === "number" ? error.retryAfter : null;
  return { detail, retryAfter };
}
