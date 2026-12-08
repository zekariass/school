import { SymbolView } from 'expo-symbols';
import { View } from 'react-native';
import { useTranslations } from 'use-intl';

import { formatMoney } from '@/lib/fees/money';
import { usePreferences } from '@/lib/preferences/preferences-provider';
import { RATE_FROM_LABEL } from '@/lib/tutor-directory/labels';
import type { RateView } from '@/lib/tutor-directory/types';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { FeedImage } from '../feed/feed-image';
import { Text } from '../ui';

/** The listing photo: a small rendition, kept in memory only; a plain mark without one. */
export function TutorPhoto({ mediaId, name, large = false }: { mediaId: string | undefined; name: string; large?: boolean }) {
  const t = useTranslations();
  const { colors, radii } = useAppTheme();
  const size = large ? 128 : 64;
  const frame = { width: size, height: size, borderRadius: radii['2xl'] };
  if (mediaId) return <FeedImage mediaId={mediaId} available={[]} variant={large ? 'SMALL' : 'THUMB'} label={t('tutorDirectory.photoAlt', { name })} style={frame} />;
  return (
    <View accessibilityElementsHidden importantForAccessibility="no-hide-descendants" style={[frame, { alignItems: 'center', justifyContent: 'center', backgroundColor: colors.muted }]}>
      <SymbolView name={{ ios: 'person.fill', android: 'person', web: 'person' }} size={size / 2} tintColor={colors.mutedForeground} />
    </View>
  );
}

export function VerifiedMark() {
  const t = useTranslations();
  return (
    <Text variant="label" tone="primary">
      {t('tutorDirectory.verified')}
    </Text>
  );
}

/** "From <amount> per hour", in the currency the API sent; "No rate given" otherwise. */
export function useRateText() {
  const t = useTranslations();
  const { locale } = usePreferences();
  return (rate: RateView | undefined | null): string => {
    if (!rate || rate.fromMinor === undefined || !rate.unit || !rate.currencyCode) return t('tutorDirectory.rate.notGiven');
    return t(RATE_FROM_LABEL[rate.unit], { amount: formatMoney(rate.fromMinor, rate.currencyCode, locale) });
  };
}
