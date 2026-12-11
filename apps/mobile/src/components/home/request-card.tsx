import { router } from 'expo-router';
import { useState } from 'react';
import { View } from 'react-native';
import { useTranslations } from 'use-intl';

import { homeServices } from '@/lib/home/services';
import { usePreferences } from '@/lib/preferences/preferences-provider';
import { localName } from '@/lib/tutor-directory/model';
import type { ProfileService } from '@/lib/tutor-directory/types';
import { bookingBlock } from '@/lib/tutoring/lessons';
import { BLOCK_LABEL } from '@/lib/tutoring/labels';

import { Button, Card, Text } from '../ui';

import { PaymentNote } from './parts';
import { HomeRequestSheet } from './request-sheet';

/**
 * The card of a tutor's profile for a **home** service (instead of the online booking bar for that service): "Request a home
 * lesson" opens the request sheet, and the screen says plainly that nothing is paid through the platform. There is no time grid, no
 * price and no Continue: the family sends up to five preferred times and the tutor answers. The button follows the service's own
 * `canBook` and says why it is off in the API's own terms; the API checks everything again at the request. No card for a tutor
 * without an active HOME service.
 */
export function HomeRequestCard({ tutorId, services }: { tutorId: string; services: readonly ProfileService[] | undefined }) {
  const t = useTranslations();
  const { locale } = usePreferences();
  const [open, setOpen] = useState(false);
  const service = homeServices(services)[0];
  if (!service) return null;
  const places = (service.areas ?? []).map((place) => localName(place.area?.name, locale)).filter(Boolean);
  const block = bookingBlock(service);

  return (
    <Card accessibilityLabel={t('mobile.home.panel.title')}>
      <Text variant="heading">{t('mobile.home.panel.title')}</Text>
      <Text>{t('mobile.home.panel.how')}</Text>
      {places.length > 0 ? <Text variant="label">{t('mobile.home.panel.places', { places: places.join(' · ') })}</Text> : null}
      {service.minNoticeHours ? <Text variant="caption">{t('mobile.home.panel.notice', { hours: service.minNoticeHours })}</Text> : null}
      <PaymentNote />
      <View style={{ gap: 8 }}>
        <Button label={t('mobile.home.panel.request')} disabled={block !== null} onPress={() => setOpen(true)} />
        {block ? (
          <Text variant="caption" accessibilityRole="summary">
            {t(BLOCK_LABEL[block])}
          </Text>
        ) : null}
        <Button variant="ghost" label={t('mobile.home.panel.mine')} onPress={() => router.push('/tutor-directory/home-requests')} />
      </View>
      {open ? <HomeRequestSheet tutorId={tutorId} service={service} onClose={() => setOpen(false)} /> : null}
    </Card>
  );
}
