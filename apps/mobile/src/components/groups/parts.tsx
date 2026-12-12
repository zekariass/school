import { SymbolView } from 'expo-symbols';
import { useCallback, useMemo } from 'react';
import { View } from 'react-native';
import { useTranslations } from 'use-intl';

import { useFormatInstant } from '@/lib/calendar/use-format-instant';
import { ageKind, childGroupsOf, isoDayIn, type Tone } from '@/lib/groups/rules';
import type { AgeGroup, GroupTutor, WeeklyTime } from '@/lib/groups/types';
import { usePreferences } from '@/lib/preferences/preferences-provider';
import { AGE_LABEL } from '@/lib/tutor-directory/labels';
import { dayName, dayShort } from '@/lib/tutor-directory/model';
import { showsTutorZone, slotClock, zoneNote } from '@/lib/tutoring/week';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { FeedImage } from '../feed/feed-image';
import { useViewerZone } from '../lessons/parts';
import { TutorPhoto, VerifiedMark } from '../tutor-directory/parts';
import { Text } from '../ui';

/** "For adults" or "For children: Primary school, Lower secondary": who a class is for (D64), in words. */
export function useAgesText() {
  const t = useTranslations();
  return useCallback(
    (groups: readonly AgeGroup[] | undefined): string => {
      const kind = ageKind(groups);
      if (kind === 'adults') return t('mobile.groups.ages.adults');
      if (kind === 'children') return t('mobile.groups.ages.children', { groups: childGroupsOf(groups).map((group) => t(AGE_LABEL[group])).join(', ') });
      return (groups ?? []).map((group) => t(AGE_LABEL[group])).join(', ');
    },
    [t],
  );
}

/**
 * Weekly times in **the person's zone** (their place, D42) with the zone named: the weekday and the clock of the first class, the
 * date of it in the person's calendar, and the class's own zone only where its clock differs at that moment. Nothing is rounded: the
 * instants are the API's.
 */
export function useGroupTimes() {
  const t = useTranslations();
  const { locale } = usePreferences();
  const zone = useViewerZone();
  const formatInstant = useFormatInstant(zone);
  return useMemo(() => {
    const ms = (instant: string | undefined) => (instant ? Date.parse(instant) : Number.NaN);
    return {
      zone,
      /** "Tue 4:00 PM": the weekday and the clock of the first class in the person's zone. */
      short: (time: Pick<WeeklyTime, 'firstSessionAt'>): string => (time.firstSessionAt ? `${dayShort(isoDayIn(time.firstSessionAt, zone), locale)} ${slotClock(time.firstSessionAt, zone, locale)}` : ''),
      /** "Every Tuesday". */
      weekday: (time: Pick<WeeklyTime, 'firstSessionAt'>): string => (time.firstSessionAt ? t('mobile.groups.rhythm.weekday', { day: dayName(isoDayIn(time.firstSessionAt, zone), locale) }) : ''),
      clock: (instant: string | undefined): string => (instant ? slotClock(instant, zone, locale) : ''),
      /** The day and clock of an instant, in the person's calendar. */
      when: (instant: string | undefined): string => (instant ? formatInstant(instant) : ''),
      yourZone: (instant: string | undefined): string => (Number.isNaN(ms(instant)) ? '' : t('mobile.groups.rhythm.yourZone', { zone: zoneNote(zone, ms(instant)) })),
      classZone: (time: Pick<WeeklyTime, 'firstSessionAt' | 'timeZone'>): string =>
        time.timeZone && !Number.isNaN(ms(time.firstSessionAt)) && showsTutorZone(zone, time.timeZone, ms(time.firstSessionAt)) ? t('mobile.groups.rhythm.classZone', { zone: zoneNote(time.timeZone, ms(time.firstSessionAt)) }) : '',
    };
  }, [formatInstant, locale, t, zone]);
}

/** The class's approved picture (a small rendition in lists, the next size on the class screen) or a quiet mark; hidden from screen readers when none. */
export function ClassImage({ mediaId, title, large = false, height }: { mediaId: string | undefined; title: string; large?: boolean; height: number }) {
  const t = useTranslations();
  const { colors, radii } = useAppTheme();
  const frame = { width: '100%' as const, height, borderRadius: radii.xl, overflow: 'hidden' as const };
  if (mediaId) return <FeedImage mediaId={mediaId} available={[]} variant={large ? 'SMALL' : 'THUMB'} label={t('mobile.groups.card.image', { title })} style={frame} />;
  return (
    <View accessibilityElementsHidden importantForAccessibility="no-hide-descendants" style={[frame, { alignItems: 'center', justifyContent: 'center', backgroundColor: colors.muted }]}>
      <SymbolView name={{ ios: 'person.3.fill', android: 'groups', web: 'groups' }} size={36} tintColor={colors.mutedForeground} />
    </View>
  );
}

/** The tutor of a class: photo, public name and VERIFIED only when the API says so. */
export function TutorLine({ tutor }: { tutor: GroupTutor | undefined }) {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const name = tutor?.displayName ?? t('mobile.lessons.confirm.tutorFallback');
  return (
    <View style={{ flexDirection: 'row', alignItems: 'center', gap: spacing[3] }}>
      <TutorPhoto mediaId={tutor?.photoMediaId} name={name} />
      <View style={{ flex: 1, gap: 2 }}>
        <Text variant="label">{name}</Text>
        {tutor?.verified ? <VerifiedMark /> : null}
      </View>
    </View>
  );
}

/** A small status pill: the word carries the meaning, the colour only helps. */
export function Pill({ label, tone }: { label: string; tone: Tone }) {
  const { colors, radii } = useAppTheme();
  const color = tone === 'good' ? colors.success : tone === 'bad' ? colors.destructive : colors.mutedForeground;
  return (
    <View style={{ alignSelf: 'flex-start', borderRadius: radii.full, borderWidth: 1, borderColor: color, paddingHorizontal: 10, paddingVertical: 2 }}>
      <Text variant="caption" dense style={{ color }}>
        {label}
      </Text>
    </View>
  );
}
