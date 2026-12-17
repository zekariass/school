import { useCallback } from 'react';

import { formatInstant } from '@/lib/calendar/format-instant';
import { useDisplayZone } from '@/lib/country/place';
import { usePreferences } from '@/lib/preferences/preferences-provider';

/** An instant as a date and time in the person's own place and calendar (D42), never the phone's zone by accident. */
export function useFormatDate(): (instant: string) => string {
  const { locale, calendar } = usePreferences();
  const timeZone = useDisplayZone();
  return useCallback((instant: string) => formatInstant(instant, { locale, calendar, timeZone }), [locale, calendar, timeZone]);
}
