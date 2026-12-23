import { router } from 'expo-router';
import { useState } from 'react';
import { useTranslations } from 'use-intl';

import { homeServices } from '@/lib/home/services';
import { usePreferences } from '@/lib/preferences/preferences-provider';
import { localName } from '@/lib/tutor-directory/model';
import type { ProfileService } from '@/lib/tutor-directory/types';

import { Button, Card, Text } from '../ui';

import { PaymentNote } from './parts';
import { HomeRequestSheet } from './request-sheet';

/**
 * The information card of a tutor's profile for a **home** service: how a home lesson works, the areas, the notice and the plain
 * statement that nothing is paid through the platform, with the way to "My home requests". The action itself ("Request a home
 * lesson") is in the profile's bottom bar (`HomeRequestButton`, `components/tutoring/booking-bar.tsx`). There is no time grid, no
 * price and no Continue: the family sends up to five preferred times and the tutor answers. No card for a tutor without an active
 * HOME service.
 */
export function HomeRequestCard({ services }: { services: readonly ProfileService[] | undefined }) {
  const t = useTranslations();
  const { locale } = usePreferences();
  const service = homeServices(services)[0];
  if (!service) return null;
  const places = (service.areas ?? []).map((place) => localName(place.area?.name, locale)).filter(Boolean);

  return (
    <Card accessibilityLabel={t('mobile.home.panel.title')}>
      <Text variant="heading">{t('mobile.home.panel.title')}</Text>
      <Text>{t('mobile.home.panel.how')}</Text>
      {places.length > 0 ? <Text variant="label">{t('mobile.home.panel.places', { places: places.join(' · ') })}</Text> : null}
      {service.minNoticeHours ? <Text variant="caption">{t('mobile.home.panel.notice', { hours: service.minNoticeHours })}</Text> : null}
      <PaymentNote />
      <Button variant="secondary" label={t('mobile.home.panel.mine')} onPress={() => router.push('/tutor-directory/home-requests')} />
    </Card>
  );
}

/**
 * "Request a home lesson": the button and the request sheet it opens (the existing one: it asks no address, no price, no payment).
 * Disabled while the service's own `canBook` says it cannot be asked for (the caller shows why, `bookingBlock`). Mounted inside a
 * sheet, its request sheet is a child of that sheet, never a sibling (a second modal opened from a sheet goes inside it);
 * `onClosed` lets that parent close with it.
 */
export function HomeRequestButton({ tutorId, service, disabled = false, onClosed }: { tutorId: string; service: ProfileService; disabled?: boolean; onClosed?: () => void }) {
  const t = useTranslations();
  const [open, setOpen] = useState(false);
  return (
    <>
      <Button label={t('mobile.home.panel.request')} disabled={disabled} onPress={() => setOpen(true)} />
      {open ? (
        <HomeRequestSheet
          tutorId={tutorId}
          service={service}
          onClose={() => {
            setOpen(false);
            onClosed?.();
          }}
        />
      ) : null}
    </>
  );
}
