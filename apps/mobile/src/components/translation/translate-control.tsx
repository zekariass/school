import { SymbolView } from 'expo-symbols';
import { useEffect, useState, type ReactNode } from 'react';
import { ActivityIndicator, Animated, Pressable, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { languageLabel } from '@school/i18n';

import { useAnnounce } from '@/lib/a11y/use-announce';
import { usePreferences } from '@/lib/preferences/preferences-provider';
import { useAppTheme } from '@/lib/theme/theme-provider';
import { failureOf, labelOf } from '@/lib/translation/logic';
import { useReduceMotion } from '@/lib/use-reduce-motion';

import { ListGroup, ListRow, Sheet, Text } from '../ui';

import type { ContentTranslation } from './use-content-translation';

const GLOBE = { ios: 'globe', android: 'translate' } as const;

/** `inverse` for text on a dark surface (the story viewer) or a filled bubble; `color` sets the text colour of that surface. */
export type TranslateTone = { kind: 'default' } | { kind: 'inverse'; color: string };

/**
 * The "Translate" line under a text: a 44 pt button with a globe (straight into the reader's default language when only one is
 * offered, a sheet of languages otherwise), the loading state, the label of a translation with "Show original" / "Show
 * translation", and a failure in the API's words (with the seconds to wait after a 429). Renders nothing when the school offers no
 * translation here.
 */
export function TranslateControl({
  translation,
  caution = false,
  tone = { kind: 'default' },
}: {
  translation: ContentTranslation;
  /** Add the reminder that machine translations can be wrong (longer texts: announcements, events, assignments). */
  caution?: boolean;
  tone?: TranslateTone;
}) {
  const t = useTranslations();
  const { locale } = usePreferences();
  const { colors, spacing, minTouchTarget } = useAppTheme();
  const [choosing, setChoosing] = useState(false);
  const { shown, targets, last, pending, error } = translation;
  const failure = error ? failureOf(error) : null;
  const failureText = failure
    ? [failure.detail ?? t('translation.failed'), failure.retryAfter !== null ? t('translation.retryAfter', { seconds: failure.retryAfter }) : null]
        .filter(Boolean)
        .join(' ')
    : null;
  useAnnounce(failureText);
  if (targets.length === 0) return null;

  const label = shown ? labelOf(shown, translation.provider) : null;
  const provider = (key: 'google' | 'openai' | 'other') => t(`translation.providers.${key}`);
  const labelText = !label
    ? null
    : label.kind === 'human'
      ? t('translation.humanLabel')
      : label.kind === 'from'
        ? t('translation.labelFrom', { language: languageLabel(label.sourceLanguage, locale), provider: provider(label.provider) })
        : t('translation.label', { provider: provider(label.provider) });
  const inverse = tone.kind === 'inverse';
  const muted = inverse ? { color: tone.color, opacity: 0.85 } : undefined;
  const action = inverse ? { color: tone.color } : undefined;

  const translate = () => {
    if (targets.length === 1) translation.request(targets[0]!);
    else setChoosing(true);
  };

  const button = (text: string, onPress: () => void, a11y?: string, icon = true) => (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={a11y ?? text}
      accessibilityState={{ disabled: pending, busy: pending }}
      disabled={pending}
      onPress={onPress}
      style={{ minHeight: minTouchTarget, flexDirection: 'row', alignItems: 'center', gap: 6, paddingEnd: spacing[2] }}>
      {icon ? <SymbolView name={GLOBE} size={16} tintColor={inverse ? tone.color : colors.brand} /> : null}
      <Text variant="label" tone={inverse ? undefined : 'primary'} style={action}>
        {text}
      </Text>
    </Pressable>
  );

  return (
    <View style={{ gap: 2 }}>
      {labelText ? (
        <Text variant="caption" style={muted} accessibilityLiveRegion="polite">
          {labelText}
        </Text>
      ) : null}
      {shown && caution && shown.machineTranslated ? (
        <Text variant="caption" style={muted}>
          {t('translation.caution')}
        </Text>
      ) : null}
      <View style={{ flexDirection: 'row', flexWrap: 'wrap', alignItems: 'center', gap: spacing[2] }}>
        {shown
          ? button(t('translation.showOriginal'), translation.showOriginal, undefined, false)
          : last
            ? button(t('translation.showTranslation'), translation.showTranslation)
            : button(t('translation.button'), translate, t('translation.buttonAria'))}
        {pending ? (
          <View accessibilityLiveRegion="polite" style={{ flexDirection: 'row', alignItems: 'center', gap: 6 }}>
            <ActivityIndicator size="small" color={inverse ? tone.color : colors.mutedForeground} />
            <Text variant="caption" style={muted}>
              {t('translation.loading')}
            </Text>
          </View>
        ) : null}
      </View>
      {failureText ? (
        <Text variant="caption" tone={inverse ? undefined : 'destructive'} style={action} accessibilityLiveRegion="polite">
          {failureText}
        </Text>
      ) : null}
      {choosing ? (
        <Sheet visible onClose={() => setChoosing(false)} title={t('translation.menuLabel')}>
          <ListGroup>
            {targets.map((code) => (
              <ListRow
                key={code}
                title={languageLabel(code, locale)}
                accessibilityLabel={t('translation.translateInto', { language: languageLabel(code, locale) })}
                chevron={false}
                onPress={() => {
                  setChoosing(false);
                  translation.request(code);
                }}
              />
            ))}
          </ListGroup>
        </Sheet>
      ) : null}
    </View>
  );
}

/**
 * Fades the text in when the reader switches between the original and a translation (never on the first paint, and not at all
 * with "reduce motion").
 */
export function TranslationFade({ translation, children }: { translation: ContentTranslation; children: ReactNode }) {
  const reduceMotion = useReduceMotion();
  const [opacity] = useState(() => new Animated.Value(1));
  const view = translation.shown?.targetLanguage ?? 'original';
  const { switched } = translation;
  useEffect(() => {
    if (!switched || reduceMotion) return;
    opacity.setValue(0.2);
    Animated.timing(opacity, { toValue: 1, duration: 250, useNativeDriver: true }).start();
  }, [view, switched, reduceMotion, opacity]);
  return <Animated.View style={{ opacity }}>{children}</Animated.View>;
}
