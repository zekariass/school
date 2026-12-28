import { SymbolView } from 'expo-symbols';
import { View } from 'react-native';
import { useTranslations } from 'use-intl';

import { formatMoney } from '@/lib/fees/money';
import { usePreferences } from '@/lib/preferences/preferences-provider';
import { RATE_FROM_LABEL } from '@/lib/tutor-directory/labels';
import type { DirectoryCard, RateView } from '@/lib/tutor-directory/types';
import { avatarRadius } from '@/lib/theme/controls';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Avatar } from '../avatar';
import { FeedImage } from '../feed/feed-image';
import { Tag } from '../ui';

/** The listing photo: a small rendition, kept in memory only; a plain mark without one. */
export function TutorPhoto({ mediaId, name, large = false, compact = false }: { mediaId: string | undefined; name: string; large?: boolean; compact?: boolean }) {
  const t = useTranslations();
  const { colors } = useAppTheme();
  const size = large ? 88 : compact ? 60 : 64;
  const frame = { width: size, height: size, borderRadius: avatarRadius(size) };
  if (mediaId) return <FeedImage mediaId={mediaId} available={[]} variant={large ? 'SMALL' : 'THUMB'} label={t('tutorDirectory.photoAlt', { name })} style={frame} />;
  // A row of a list (`compact`) falls back to the person's initials, decoration only: the name stands beside it.
  if (compact) {
    return (
      <View accessibilityElementsHidden importantForAccessibility="no-hide-descendants">
        <Avatar name={name} size={size} />
      </View>
    );
  }
  return (
    <View accessibilityElementsHidden importantForAccessibility="no-hide-descendants" style={[frame, { alignItems: 'center', justifyContent: 'center', backgroundColor: colors.primarySoft }]}>
      <SymbolView name={{ ios: 'person.fill', android: 'person', web: 'person' }} size={size / 2} tintColor={colors.brand} />
    </View>
  );
}

/** The platform's check as a seal beside a name (the search card): the seal is labelled for screen readers. */
export function VerifiedSeal() {
  const t = useTranslations();
  const { colors } = useAppTheme();
  return (
    <View accessible accessibilityRole="image" accessibilityLabel={t('tutorDirectory.verified')}>
      <SymbolView name={{ ios: 'checkmark.seal.fill', android: 'verified', web: 'verified' }} size={18} tintColor={colors.brand} />
    </View>
  );
}

/** The platform's check of the tutor, as a small tag with a seal (only when the API says VERIFIED). */
export function VerifiedMark() {
  const t = useTranslations();
  // In its own row, so the tag keeps its width inside a column (the profile, a class's tutor line).
  return (
    <View style={{ flexDirection: 'row' }}>
      <Tag tone="primary" icon={{ ios: 'checkmark.seal.fill', android: 'verified' }} label={t('tutorDirectory.verified')} />
    </View>
  );
}

/** "From <amount> for 45 min": the lowest price of an active service with its length; the informational rate, else "No rate given". */
export function useStartingPriceText() {
  const t = useTranslations();
  const { locale } = usePreferences();
  const rateText = useRateText();
  return (card: Pick<DirectoryCard, 'startingPrice' | 'rate'>): string => {
    const price = card.startingPrice;
    if (price?.priceMinor !== undefined && price.currencyCode && price.durationMinutes !== undefined) {
      return t('mobile.tutoring.card.from', { amount: formatMoney(price.priceMinor, price.currencyCode, locale), minutes: price.durationMinutes });
    }
    return rateText(card.rate);
  };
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
