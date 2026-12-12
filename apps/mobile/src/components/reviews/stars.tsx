import { SymbolView, type SymbolViewProps } from 'expo-symbols';
import { Pressable, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { useAnnounce } from '@/lib/a11y/use-announce';
import { filledStars } from '@/lib/reviews/rules';
import { chooseRating, pickerRowWidth, starStates, starTarget } from '@/lib/reviews/stars';
import { RATINGS, type Rating } from '@/lib/reviews/types';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Text } from '../ui';

/** The star: full or outline (a shape as well as a colour, so the state never rests on colour alone). */
function Star({ filled, size }: { filled: boolean; size: number }) {
  const { colors } = useAppTheme();
  return (
    <SymbolView
      name={{ ios: filled ? 'star.fill' : 'star', android: filled ? 'star' : 'star_border', web: filled ? 'star' : 'star_border' } as SymbolViewProps['name']}
      size={size}
      tintColor={filled ? colors.primary : colors.mutedForeground}
    />
  );
}

/**
 * Five stars for a rating or an average: one picture with a text alternative ("Rated 4 out of 5"), the stars themselves hidden from
 * screen readers. Whole stars only; the number beside it is the exact value.
 */
export function StarRow({ value, size = 16 }: { value: number | undefined; size?: number }) {
  const t = useTranslations();
  const full = filledStars(value);
  const shown = value === undefined ? 0 : Math.round(value * 10) / 10;
  return (
    <View accessible accessibilityRole="image" accessibilityLabel={t('mobile.reviews.stars.rated', { rating: shown })} style={{ flexDirection: 'row', gap: 2 }}>
      <View accessibilityElementsHidden importantForAccessibility="no-hide-descendants" style={{ flexDirection: 'row', gap: 2 }}>
        {RATINGS.map((n) => (
          <Star key={n} filled={n <= full} size={size} />
        ))}
      </View>
    </View>
  );
}

/**
 * The rating picker: a radio group of five. Each star is a radio with its own name ("3 out of 5") and a checked state, at least 44 pt
 * wide and tall, and the stars up to the chosen one are full. `legend` names the group; `error` is announced beside it. Choosing the
 * chosen star again keeps it (a rating is required).
 */
export function StarPicker({ value, onChange, legend, error }: { value: Rating | undefined; onChange: (rating: Rating) => void; legend: string; error?: string | null }) {
  const t = useTranslations();
  const { minTouchTarget, spacing } = useAppTheme();
  const target = starTarget(minTouchTarget);
  useAnnounce(error);
  return (
    <View style={{ gap: spacing[2] }}>
      <Text variant="label">{legend}</Text>
      <View accessibilityRole="radiogroup" accessibilityLabel={legend} style={{ flexDirection: 'row', gap: 4, maxWidth: pickerRowWidth(target, 4) }}>
        {starStates(value).map((state) => (
          <Pressable
            key={state.rating}
            accessibilityRole="radio"
            accessibilityLabel={t('mobile.reviews.stars.option', { rating: state.rating })}
            accessibilityState={{ checked: state.checked }}
            onPress={() => {
              const next = chooseRating(value, state.rating);
              if (next) onChange(next);
            }}
            style={{ width: target, height: target, alignItems: 'center', justifyContent: 'center' }}>
            <Star filled={state.filled} size={32} />
          </Pressable>
        ))}
      </View>
      {error ? (
        <Text variant="caption" tone="destructive" accessibilityLiveRegion="polite">
          {error}
        </Text>
      ) : null}
    </View>
  );
}
