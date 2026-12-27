"use client";

import { useMutation, useQuery } from "@tanstack/react-query";
import { useState } from "react";
import { targetLanguages, type TranslatedContent, type TranslationArea } from "@/lib/translation/logic";
import {
  TRANSLATION_CAPABILITIES_GC_MS,
  TRANSLATION_CAPABILITIES_STALE_MS,
  fetchTranslationCapabilities,
  tk,
} from "@/lib/translation/queries";

/**
 * Whether a school offers machine translation, where and into which languages. Asked once per school (every Translate
 * button of a page shares the answer); `null` asks nothing. A refusal (not a member, 404) simply means no button.
 */
export function useTranslationCapabilities(schoolId: string | null | undefined) {
  return useQuery({
    queryKey: tk.capabilities(schoolId ?? ""),
    queryFn: () => fetchTranslationCapabilities(schoolId!),
    enabled: !!schoolId,
    staleTime: TRANSLATION_CAPABILITIES_STALE_MS,
    gcTime: TRANSLATION_CAPABILITIES_GC_MS,
    retry: false,
  });
}

export interface ContentTranslationOptions {
  area: TranslationArea;
  /** The school whose switch and languages apply; nothing is offered without one. */
  schoolId: string | null | undefined;
  /** Whether the item's own flags and state allow it (published, visible, `translatable`, ...): what the API said, nothing more. */
  allowed: boolean;
  /** Identifies the text shown: when it changes (another story, another item), what was translated for the previous one is dropped. */
  itemKey: string;
  /** The language the text was written in, when the API knows it (it is left out of the menu). */
  sourceLanguage?: string | null;
  /** Calls the area's translate endpoint. */
  translate: (language: string) => Promise<TranslatedContent>;
  /** Called when the reader asks for a translation (a story pauses, for instance). */
  onRequest?: () => void;
}

export interface ContentTranslation {
  /** The translation on screen, or null while the original is shown. */
  shown: TranslatedContent | null;
  /** The languages offered, the reader's default first; empty means "show nothing". */
  targets: readonly string[];
  /** A translation already received that can be shown again without asking. */
  last: TranslatedContent | null;
  pending: boolean;
  error: unknown;
  /** The provider the school uses (for the label when an answer leaves it out). */
  provider: string | null;
  /** True once the reader switched between original and translation (the swap fades in, the first paint does not). */
  switched: boolean;
  /** Which view is on screen ("original" or a language): a key for the fade. */
  viewKey: string;
  request: (language: string) => void;
  showOriginal: () => void;
  showTranslation: () => void;
}

interface State {
  key: string;
  results: Record<string, TranslatedContent>;
  showing: string | null;
  last: string | null;
  switched: boolean;
}

const empty = (key: string): State => ({ key, results: {}, showing: null, last: null, switched: false });

/**
 * The state of one translatable text. The translated text lives only here, in component memory (and for the duration of
 * the call in a mutation with `gcTime: 0`): never in the query cache, storage, a URL, the title, a toast or a log. Each
 * language is asked for once per item while the component lives.
 */
export function useContentTranslation(options: ContentTranslationOptions): ContentTranslation {
  const { area, schoolId, allowed, itemKey, sourceLanguage, translate, onRequest } = options;
  const capabilities = useTranslationCapabilities(allowed ? schoolId : null);
  const [stored, setState] = useState<State>(() => empty(itemKey));
  const state = stored.key === itemKey ? stored : empty(itemKey);
  const mutation = useMutation({
    mutationFn: ({ language }: { language: string; key: string }) => translate(language),
    gcTime: 0,
  });

  const targets = allowed ? targetLanguages(capabilities.data, area, sourceLanguage) : [];
  const mine = mutation.variables?.key === itemKey;

  const update = (next: (current: State) => State) => setState((current) => next(current.key === itemKey ? current : empty(itemKey)));

  const request = (language: string) => {
    if (mutation.isPending) return;
    onRequest?.();
    const known = state.results[language];
    if (known) {
      update((s) => ({ ...s, showing: language, last: language, switched: true }));
      return;
    }
    mutation.mutate(
      { language, key: itemKey },
      {
        onSuccess: (result, variables) =>
          setState((current) => {
            const base = current.key === variables.key ? current : empty(variables.key);
            return { ...base, results: { ...base.results, [language]: result }, showing: language, last: language, switched: true };
          }),
      },
    );
  };

  const shown = state.showing ? (state.results[state.showing] ?? null) : null;
  return {
    shown,
    targets,
    last: state.last ? (state.results[state.last] ?? null) : null,
    pending: mine && mutation.isPending,
    error: mine && mutation.isError ? mutation.error : null,
    provider: capabilities.data?.provider ?? null,
    switched: state.switched,
    viewKey: state.showing ?? "original",
    request,
    showOriginal: () => update((s) => ({ ...s, showing: null, switched: true })),
    showTranslation: () => update((s) => (s.last ? { ...s, showing: s.last, switched: true } : s)),
  };
}
