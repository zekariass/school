import { useCallback } from 'react';
import { View } from 'react-native';
import { useTranslations } from 'use-intl';

import { useFormatInstant } from '@/lib/calendar/use-format-instant';
import { usePlace } from '@/lib/country/place';
import { knownStatus, statusTone } from '@/lib/lessons/rules';
import type { BookingStatus } from '@/lib/lessons/types';
import { deviceZone, showsTutorZone, zoneNote } from '@/lib/tutoring/week';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Text } from '../ui';

/** The zone times are shown in: the person's place (D42), the phone's only until the place is known. */
export function useViewerZone(): string {
  return usePlace()?.timeZone ?? deviceZone();
}

/**
 * A lesson's time as two lines: the day and the start in the person's zone and display calendar (the zone named), and the tutor's
 * own zone only when its clock differs at that moment. Nothing is cut or rounded: the instants are the API's.
 */
export function useLessonTime() {
  const t = useTranslations();
  const zone = useViewerZone();
  const formatInstant = useFormatInstant(zone);
  return useCallback(
    (startsAt: string | undefined, tutorZone?: string) => {
      const ms = startsAt ? Date.parse(startsAt) : Number.NaN;
      if (Number.isNaN(ms)) return { when: '', zone: '', tutorZone: '' };
      return {
        when: formatInstant(startsAt!),
        zone: t('mobile.lessons.when.zone', { zone: zoneNote(zone, ms) }),
        tutorZone: tutorZone && showsTutorZone(zone, tutorZone, ms) ? t('mobile.lessons.when.tutorZone', { zone: zoneNote(tutorZone, ms) }) : '',
      };
    },
    [formatInstant, t, zone],
  );
}

/** A lesson's status as a small pill: the word carries the meaning, the colour only helps. */
export function StatusPill({ status }: { status: BookingStatus | undefined }) {
  const t = useTranslations();
  const { colors, radii } = useAppTheme();
  const known = knownStatus(status);
  const tone = statusTone(known);
  const color = tone === 'good' ? colors.success : tone === 'bad' ? colors.destructive : colors.mutedForeground;
  return (
    <View style={{ alignSelf: 'flex-start', borderRadius: radii.full, borderWidth: 1, borderColor: color, paddingHorizontal: 10, paddingVertical: 2 }}>
      <Text variant="caption" dense style={{ color }}>
        {t(`mobile.lessons.status.${known}`)}
      </Text>
    </View>
  );
}
