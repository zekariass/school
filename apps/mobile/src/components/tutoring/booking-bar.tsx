import { useState } from 'react';
import { View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { useTranslations } from 'use-intl';

import { formatMoney } from '@/lib/fees/money';
import { usePreferences } from '@/lib/preferences/preferences-provider';
import type { DirectoryProfile } from '@/lib/tutor-directory/types';
import { onlineServices } from '@/lib/home/services';
import { lowestPrice } from '@/lib/tutoring/lessons';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Button, Text } from '../ui';

import { BookingSheet } from './booking-sheet';
import { SCREEN_INSET } from '@/lib/theme/layout';

/**
 * The bar fixed to the bottom of a tutor's profile: "From <price> for <length>" and "Book a lesson", which opens the booking sheet.
 * A tutor with no individual online lesson has no bar (a home service has its own card). The price is the API's lowest price of an active service, in its currency.
 */
export function BookingBar({ profile }: { profile: DirectoryProfile }) {
  const t = useTranslations();
  const { locale } = usePreferences();
  const { colors, spacing } = useAppTheme();
  const insets = useSafeAreaInsets();
  const [open, setOpen] = useState(false);
  // A HOME service is asked for with its own card (no time grid, no price, no payment): the bar and the sheet carry online services only.
  const services = onlineServices(profile.services);
  if (services.length === 0) return null;
  const price = lowestPrice(services);
  const text =
    price?.priceMinor !== undefined && price.currencyCode && price.durationMinutes !== undefined
      ? t('mobile.tutoring.card.from', { amount: formatMoney(price.priceMinor, price.currencyCode, locale), minutes: price.durationMinutes })
      : null;

  return (
    <View
      style={{
        flexDirection: 'row',
        alignItems: 'center',
        gap: spacing[3],
        paddingHorizontal: SCREEN_INSET,
        paddingTop: spacing[3],
        paddingBottom: Math.max(insets.bottom, spacing[3]),
        backgroundColor: colors.card,
        borderTopWidth: 1,
        borderTopColor: colors.border,
      }}>
      {text ? (
        <Text variant="label" style={{ flex: 1 }}>
          {text}
        </Text>
      ) : (
        <View style={{ flex: 1 }} />
      )}
      <View style={{ flex: text ? 1 : 2 }}>
        <Button label={t('mobile.tutoring.book.open')} onPress={() => setOpen(true)} />
      </View>
      {open ? <BookingSheet profile={profile} onClose={() => setOpen(false)} /> : null}
    </View>
  );
}
