import { SymbolView, type SymbolViewProps } from 'expo-symbols';
import { memo } from 'react';
import { View } from 'react-native';
import { useTranslations } from 'use-intl';

import { useLooseT } from '@/lib/calendar/use-labels';
import { usePreferences } from '@/lib/preferences/preferences-provider';
import { periodLabel, statusLook, teacherNames, timeRange, zoneDiffers, type Lesson } from '@/lib/timetable/lessons';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Text } from '../ui';

/**
 * One lesson of a day: its own wall-clock times (never converted to the phone's zone), the subject, the class when the list mixes
 * classes, the room and the teachers. A substituted, cancelled or room-changed lesson also says so in words next to an icon
 * (never colour alone); a cancelled one is struck through. The whole row is one element for screen readers.
 */
export const LessonRow = memo(function LessonRow({ lesson, showClass, displayZone }: { lesson: Lesson; showClass: boolean; displayZone: string | null }) {
  const t = useTranslations();
  const tx = useLooseT();
  const { locale } = usePreferences();
  const { colors, radii, spacing } = useAppTheme();
  const look = statusLook(lesson.status);
  const changed = lesson.status !== 'SCHEDULED';
  const cancelled = lesson.status === 'CANCELLED';
  const { start, end } = timeRange(lesson);
  const subject = lesson.subjectName?.trim() || t('mobile.timetable.lesson.unknownSubject');
  const period = periodLabel(lesson.periodLabels, locale) ?? t('mobile.timetable.lesson.period', { number: lesson.periodNo });
  const names = teacherNames(lesson).join(', ');
  const teachers = names ? (lesson.status === 'SUBSTITUTED' ? t('mobile.timetable.lesson.substitute', { names }) : t('mobile.timetable.lesson.teachers', { names })) : null;
  const room = lesson.roomName ? t('mobile.timetable.lesson.room', { name: lesson.roomName }) : null;
  const zone = zoneDiffers(lesson.timeZone, displayZone) ? t('mobile.timetable.lesson.zone', { zone: lesson.timeZone }) : null;
  const statusText = changed ? tx(look.labelKey) : null;
  const tone = colors[look.tone];

  const label = [subject, `${start}–${end}`, period, showClass ? lesson.className : null, room, teachers, zone, statusText].filter(Boolean).join('. ');
  const struck = cancelled ? ({ textDecorationLine: 'line-through', color: colors.mutedForeground } as const) : undefined;

  return (
    <View
      accessible
      accessibilityLabel={label}
      style={{
        flexDirection: 'row',
        gap: spacing[3],
        padding: spacing[3],
        borderRadius: radii.xl,
        backgroundColor: colors.card,
        borderWidth: 1,
        borderColor: changed ? tone : colors.border,
      }}>
      <View style={{ minWidth: 52, alignItems: 'flex-start' }} accessibilityElementsHidden importantForAccessibility="no-hide-descendants">
        <Text variant="label" style={struck}>
          {start}
        </Text>
        <Text variant="caption">{end}</Text>
      </View>
      <View style={{ flex: 1, gap: 2 }} accessibilityElementsHidden importantForAccessibility="no-hide-descendants">
        <Text variant="label" style={struck}>
          {subject}
        </Text>
        <Text variant="caption">{[period, showClass ? lesson.className : null, room].filter(Boolean).join(' · ')}</Text>
        {teachers ? <Text variant="caption">{teachers}</Text> : null}
        {zone ? <Text variant="caption">{zone}</Text> : null}
        {changed ? (
          <View style={{ flexDirection: 'row', alignItems: 'center', gap: 6, marginTop: 2 }}>
            <SymbolView name={{ ios: look.icon.ios, android: look.icon.android, web: look.icon.android } as SymbolViewProps['name']} size={16} tintColor={tone} />
            <Text variant="caption" style={{ color: colors.foreground }}>
              {statusText}
            </Text>
          </View>
        ) : null}
      </View>
    </View>
  );
});
