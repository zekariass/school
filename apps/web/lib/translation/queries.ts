import type { components } from "@school/api-client";
import { getBrowserApi } from "@/lib/api-client";
import { unwrap } from "@/lib/api-error";

export type TranslationCapabilities = components["schemas"]["TranslationCapabilities"];
export type ItemTranslation = components["schemas"]["ItemTranslationView"];

/** How long the capabilities stay fresh and in memory (they hold no personal data: provider, languages, switches). */
export const TRANSLATION_CAPABILITIES_STALE_MS = 5 * 60_000;
export const TRANSLATION_CAPABILITIES_GC_MS = 10 * 60_000;

/**
 * Query keys of translation. Only the capabilities are a query: a translated text is never cached by TanStack Query
 * (it lives in the state of the component that asked for it, see `useContentTranslation`).
 */
export const tk = {
  all: ["translation"] as const,
  capabilities: (schoolId: string) => ["translation", schoolId, "capabilities"] as const,
};

export const fetchTranslationCapabilities = async (schoolId: string) =>
  unwrap(await getBrowserApi().GET("/api/v1/schools/{schoolId}/translation/capabilities", { params: { path: { schoolId } } }));
