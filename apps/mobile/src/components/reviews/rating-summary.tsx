import { SymbolView, type SymbolViewProps } from 'expo-symbols';
import { View } from 'react-native';
import { useTranslations } from 'use-intl';

import { ratingLine } from '@/lib/reviews/rules';
import type { DirectoryRating } from '@/lib/reviews/types';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Text } from '../ui';

import { StarRow } from './stars';

/**
 * The average and the number of reviews, and "recently booked" where the API sent them (the directory's card and profile). Both are
 * absent until the platform's minimums are met (and while reviews are off), and then **nothing is drawn**: no "0 reviews", no empty
 * stars and no explanation. The numbers are exactly what the API said. A rating never changes the order of the directory.
 */
export function RatingSummary({ rating, recentlyBooked }: { rating: DirectoryRating | undefined; recentlyBooked: number | undefined }) {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const line = ratingLine(rating, recentlyBooked);
  if (!line) return null;
  return (
    <View style={{ gap: spacing[1] }}>
      {line.average ? (
        <View
          accessible
          accessibilityLabel={line.count !== null ? t('mobile.reviews.summary.label', { average: line.average, count: line.count }) : t('mobile.reviews.stars.rated', { rating: line.average })}
          style={{ flexDirection: 'row', alignItems: 'center', gap: spacing[2], flexWrap: 'wrap' }}>
          <View accessibilityElementsHidden importantForAccessibility="no-hide-descendants">
            <StarRow value={rating?.average} />
          </View>
          <Text variant="label">{line.average}</Text>
          {line.count !== null ? <Text variant="caption">{t('mobile.reviews.summary.count', { count: line.count })}</Text> : null}
        </View>
      ) : null}
      {line.recentlyBooked !== null ? (
        <View style={{ flexDirection: 'row', alignItems: 'center', gap: spacing[1] }}>
          <View accessibilityElementsHidden importantForAccessibility="no-hide-descendants">
            <SymbolView name={{ ios: 'chart.line.uptrend.xyaxis', android: 'trending_up', web: 'trending_up' } as SymbolViewProps['name']} size={16} tintColor={colors.primary} />
          </View>
          <Text variant="caption">{t('mobile.reviews.summary.recentlyBooked', { count: line.recentlyBooked })}</Text>
        </View>
      ) : null}
    </View>
  );
}
