import type { ReactNode } from 'react';
import { View } from 'react-native';

import { TranslateControl, TranslationFade, type TranslateTone } from './translate-control';
import { useContentTranslation, type ContentTranslationOptions } from './use-content-translation';

/**
 * One text with its "Translate" line: `render` draws the text exactly as the area draws its original (plain text through
 * `LinkedText`, the area's own style), so a translation looks like the text it replaces. `lang` is the language of what is shown
 * (for the screen reader). An item with a title and a body uses `useContentTranslation` and `TranslateControl` directly.
 */
export function TranslatableText({
  text,
  render,
  caution,
  tone,
  ...options
}: ContentTranslationOptions & {
  text: string;
  render: (text: string, lang: string | undefined) => ReactNode;
  caution?: boolean;
  tone?: TranslateTone;
}) {
  const translation = useContentTranslation(options);
  const shown = translation.shown;
  return (
    <View style={{ gap: 4 }}>
      <TranslationFade translation={translation}>{render(shown?.body ?? text, shown ? shown.targetLanguage : (options.sourceLanguage ?? undefined))}</TranslationFade>
      <TranslateControl translation={translation} caution={caution ?? false} {...(tone ? { tone } : {})} />
    </View>
  );
}
