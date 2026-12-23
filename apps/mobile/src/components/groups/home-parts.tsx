import { SymbolView, type SymbolViewProps } from 'expo-symbols';
import { View } from 'react-native';
import { useTranslations } from 'use-intl';

import { areaNameOf, homePriceLine, knownPlaceReason, knownPlaceStatus, placeTone } from '@/lib/groups/places';
import type { GroupArea } from '@/lib/groups/types';
import { usePreferences } from '@/lib/preferences/preferences-provider';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { useMoney } from '../fees/fee-ui';
import { Text } from '../ui';

import { Pill } from './parts';

/** "Held in {area}": the area of a class at a place (a place, never an address). Nothing when the API sent none. */
export function AreaLine({ area }: { area: GroupArea | undefined }) {
  const t = useTranslations();
  const { locale } = usePreferences();
  const name = areaNameOf(area, locale);
  if (!name) return null;
  return <Text variant="label">{t('mobile.groups.home.heldIn', { area: name })}</Text>;
}

/**
 * The price line of a class at a place: "About X per class, paid directly to the tutor" (an informative amount the tutor gave) or "Price
 * arranged with the tutor". Never a total, a hold, a payment or a commission: nothing is paid through the platform.
 */
export function HomePriceLine({ priceMinor, currency }: { priceMinor: number | undefined; currency: string | undefined }) {
  const t = useTranslations();
  const money = useMoney();
  const line = homePriceLine(currency ? priceMinor : undefined);
  return <Text variant="caption">{line === 'informative' && priceMinor !== undefined && currency ? t('mobile.groups.home.priceInformative', { amount: money(priceMinor, currency) }) : t('mobile.groups.home.priceArranged')}</Text>;
}

/** The sentence on every screen of a class at a place: nothing is paid, held or charged through the platform. */
export function HomeNote() {
  const t = useTranslations();
  const { colors, radiusRoles, spacing } = useAppTheme();
  return (
    <View accessibilityRole="summary" style={{ flexDirection: 'row', gap: spacing[2], alignItems: 'flex-start', padding: spacing[3], borderRadius: radiusRoles.card, backgroundColor: colors.primarySoft }}>
      <View accessibilityElementsHidden importantForAccessibility="no-hide-descendants">
        <SymbolView name={{ ios: 'info.circle', android: 'info', web: 'info' } as SymbolViewProps['name']} size={18} tintColor={colors.brand} />
      </View>
      <Text variant="caption" style={{ flex: 1, color: colors.brand }}>
        {t('mobile.groups.home.paymentNote')}
      </Text>
    </View>
  );
}

/** The chip of a place's state: the word carries the meaning, the colour only helps. */
export function PlaceChip({ status }: { status: string | undefined }) {
  const t = useTranslations();
  const known = knownPlaceStatus(status);
  return <Pill label={t(`mobile.groups.home.status.${known}`)} tone={placeTone(known)} />;
}

/** The words of a reason code (a person's, or the system's EXPIRED / the class time ended): a code the app does not know reads "the class time ended or changed". */
export function usePlaceReasonText(): (code: string | undefined) => string {
  const t = useTranslations();
  return (code) => t(`mobile.groups.home.reasons.${knownPlaceReason(code)}`);
}
