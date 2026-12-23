import { useState } from 'react';
import { View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { useTranslations } from 'use-intl';

import { formatMoney } from '@/lib/fees/money';
import { usePreferences } from '@/lib/preferences/preferences-provider';
import type { DirectoryProfile, ProfileService } from '@/lib/tutor-directory/types';
import { homeServices, onlineServices } from '@/lib/home/services';
import { barLayout } from '@/lib/tutoring/bar';
import { bookingBlock, lowestPrice } from '@/lib/tutoring/lessons';
import { BLOCK_LABEL } from '@/lib/tutoring/labels';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { HomeRequestButton } from '../home/request-card';
import { Button, Sheet, Text } from '../ui';

import { BookingSheet } from './booking-sheet';
import { MessageTutorButton, useMayMessage } from './message-tutor-button';
import { SCREEN_INSET } from '@/lib/theme/layout';

/**
 * The bar fixed to the bottom of a tutor's profile: the one place for what to do next. It is there whenever there is an action,
 * and the actions follow what the tutor offers (the API's active services) and whether the API lets this person message:
 * online lessons: "From <price> for <length>", "Book a lesson" (the booking sheet) and a compact "Message tutor";
 * home lessons only: "Request a home lesson" (the request sheet; no price, no payment through the platform) and "Message tutor";
 * both: "Book a lesson" and "More options" (the home request and the message, in a sheet).
 * The price is the API's lowest price of an active service, in its currency; the home button follows the service's own `canBook` and
 * says why it is off. The request sheet is the existing one (no address is asked there), and when it is opened from "More options"
 * its request sheet is mounted inside that sheet, never beside it.
 */
export function BookingBar({ profile }: { profile: DirectoryProfile }) {
  const t = useTranslations();
  const { locale } = usePreferences();
  const { colors, spacing } = useAppTheme();
  const insets = useSafeAreaInsets();
  const [booking, setBooking] = useState(false);
  const [more, setMore] = useState(false);
  const online = onlineServices(profile.services);
  const home: ProfileService | undefined = homeServices(profile.services)[0];
  const accepting = profile.settings?.acceptingLearners;
  const canMessage = useMayMessage(profile.tutorId, accepting);
  const layout = barLayout({ online: online.length > 0, home: Boolean(home), canMessage });
  if (layout === 'none') return null;

  const price = lowestPrice(online);
  const priceText =
    layout !== 'home' && layout !== 'message' && price?.priceMinor !== undefined && price.currencyCode && price.durationMinutes !== undefined
      ? t('mobile.tutoring.card.from', { amount: formatMoney(price.priceMinor, price.currencyCode, locale), minutes: price.durationMinutes })
      : null;
  const homeBlock = home ? bookingBlock(home) : null;
  const homeNote = homeBlock ? (
    <Text variant="caption" accessibilityRole="summary">
      {t(BLOCK_LABEL[homeBlock])}
    </Text>
  ) : null;

  return (
    <View
      style={{
        gap: spacing[2],
        paddingHorizontal: SCREEN_INSET,
        paddingTop: spacing[3],
        paddingBottom: Math.max(insets.bottom, spacing[3]),
        backgroundColor: colors.card,
        borderTopWidth: 1,
        borderTopColor: colors.border,
      }}>
      {priceText ? <Text variant="label">{priceText}</Text> : null}
      {layout === 'home' ? homeNote : null}
      <View style={{ flexDirection: 'row', alignItems: 'center', gap: spacing[3] }}>
        {layout === 'online' || layout === 'home' ? <MessageTutorButton tutorId={profile.tutorId} accepting={accepting} fullWidth={false} /> : null}
        {layout === 'both' ? <Button variant="secondary" fullWidth={false} label={t('mobile.tutoring.more.open')} accessibilityState={{ expanded: more }} onPress={() => setMore(true)} /> : null}
        {layout === 'message' ? <View style={{ flex: 1 }}><MessageTutorButton tutorId={profile.tutorId} accepting={accepting} variant="secondary" /></View> : null}
        {layout === 'online' || layout === 'both' ? (
          <View style={{ flex: 1 }}>
            <Button label={t('mobile.tutoring.book.open')} onPress={() => setBooking(true)} />
          </View>
        ) : null}
        {layout === 'home' && home && profile.tutorId ? (
          <View style={{ flex: 1 }}>
            <HomeRequestButton tutorId={profile.tutorId} service={home} disabled={homeBlock !== null} />
          </View>
        ) : null}
      </View>

      {booking ? <BookingSheet profile={profile} onClose={() => setBooking(false)} /> : null}
      {more ? (
        <Sheet visible title={t('mobile.tutoring.more.title')} onClose={() => setMore(false)}>
          {home && profile.tutorId ? (
            <View style={{ gap: spacing[2] }}>
              {/* Its request sheet is mounted by the button inside this sheet: a second modal opened from a sheet goes inside that sheet. */}
              <HomeRequestButton tutorId={profile.tutorId} service={home} disabled={homeBlock !== null} onClosed={() => setMore(false)} />
              {homeNote}
            </View>
          ) : null}
          <MessageTutorButton tutorId={profile.tutorId} accepting={accepting} variant="secondary" onBeforeNavigate={() => setMore(false)} />
        </Sheet>
      ) : null}
    </View>
  );
}
