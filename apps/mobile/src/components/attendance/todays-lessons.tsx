import { router } from 'expo-router';
import { SymbolView, type SymbolViewProps } from 'expo-symbols';
import { Pressable, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { useSlotLabel } from '@/components/attendance/date-switcher';
import { SectionLabel, Tag, Text } from '@/components/ui';
import { useTodaysLessons } from '@/lib/attendance/my-lessons';
import { formatTimeIn, formatTimes } from '@/lib/attendance/period-time';
import { usePreferences } from '@/lib/preferences/preferences-provider';
import { useAppTheme } from '@/lib/theme/theme-provider';

/**
 * "Today's lessons" on the teacher's Classes tab: the lessons the teacher teaches today in the school's published timetable
 * (substituted ones included), each one a tap to the roll of that period. It shows only when there is something to take (no
 * timetable, no lesson today, no connection: nothing), and the roll screen decides everything else, so a lesson whose roll
 * the teacher may not take is not listed.
 */
export function TodaysLessons({ schoolIds }: { schoolIds: readonly string[] }) {
  const t = useTranslations();
  const { colors, radiusRoles, borderWidths, spacing, minTouchTarget } = useAppTheme();
  const { locale } = usePreferences();
  const slotLabel = useSlotLabel();
  const lessons = useTodaysLessons(schoolIds);
  if (lessons.length === 0) return null;

  return (
    <View style={{ gap: spacing[3] }}>
      <SectionLabel label={t('mobile.attendance.today.title')} />
      <Text variant="caption">{t('mobile.attendance.today.body')}</Text>
      <View style={{ borderRadius: radiusRoles.card, borderWidth: borderWidths.hairline, borderColor: colors.border, backgroundColor: colors.card, overflow: 'hidden' }}>
        {lessons.map((lesson, index) => {
          const from = formatTimeIn(lesson.startsAt, lesson.timeZone, locale);
          const to = formatTimeIn(lesson.endsAt, lesson.timeZone, locale);
          const times = formatTimes(lesson.startsAt, lesson.endsAt, lesson.timeZone, locale);
          const line = [lesson.subjectName, lesson.className].filter(Boolean).join(' · ');
          const covering = !lesson.taken && lesson.state === 'SUBSTITUTED';
          const state = lesson.taken ? t('mobile.attendance.today.taken') : covering ? t('mobile.attendance.today.covering') : t('mobile.attendance.today.take');
          // Roll taken is a success, a roll still to take a warning, a lesson the teacher covers is information: the words say it too.
          const tone = lesson.taken ? 'success' : covering ? 'info' : 'warning';
          const bar = lesson.taken ? colors.successFill : covering ? colors.infoFill : colors.warningFill;
          return (
            <Pressable
              key={`${lesson.classId}-${lesson.slot}`}
              accessibilityRole="button"
              accessibilityLabel={t('mobile.attendance.today.lessonLabel', { slot: slotLabel(lesson.slot), lesson: line, times, state })}
              onPress={() => router.push({ pathname: '/class/[classId]/attendance', params: { classId: lesson.classId, slot: lesson.slot } })}
              style={({ pressed }) => ({
                flexDirection: 'row',
                alignItems: 'center',
                gap: spacing[3],
                minHeight: minTouchTarget + 24,
                paddingVertical: spacing[3],
                paddingHorizontal: spacing[3],
                borderTopWidth: index > 0 ? borderWidths.hairline : 0,
                borderTopColor: colors.border,
                backgroundColor: pressed ? colors.pressed : 'transparent',
              })}>
              <View style={{ width: 56, gap: 2 }}>
                <Text variant="label" dense>
                  {from}
                </Text>
                <Text variant="caption" dense>
                  {to}
                </Text>
              </View>
              <View accessibilityElementsHidden importantForAccessibility="no-hide-descendants" style={{ alignSelf: 'stretch', width: 3, borderRadius: 2, backgroundColor: bar }} />
              <View style={{ flex: 1, gap: spacing[1] }}>
                <Text variant="label">{`${slotLabel(lesson.slot)} · ${lesson.subjectName ?? ''}`.replace(/ · $/, '')}</Text>
                {lesson.className ? <Text variant="caption">{lesson.className}</Text> : null}
                <View style={{ alignSelf: 'flex-start' }}>
                  <Tag tone={tone} label={state} />
                </View>
              </View>
              <SymbolView name={{ ios: 'chevron.right', android: 'chevron_right', web: 'chevron_right' } as SymbolViewProps['name']} size={14} tintColor={colors.tertiaryForeground} />
            </Pressable>
          );
        })}
      </View>
    </View>
  );
}
