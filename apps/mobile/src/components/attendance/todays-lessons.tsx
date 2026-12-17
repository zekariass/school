import { router } from 'expo-router';
import { SymbolView, type SymbolViewProps } from 'expo-symbols';
import { Pressable, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { useSlotLabel } from '@/components/attendance/date-switcher';
import { Card, Text } from '@/components/ui';
import { useTodaysLessons } from '@/lib/attendance/my-lessons';
import { formatTimes } from '@/lib/attendance/period-time';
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
  const { colors, radii, spacing, minTouchTarget } = useAppTheme();
  const { locale } = usePreferences();
  const slotLabel = useSlotLabel();
  const lessons = useTodaysLessons(schoolIds);
  if (lessons.length === 0) return null;

  return (
    <Card>
      <View style={{ gap: spacing[3] }}>
        <View style={{ gap: spacing[1] }} accessibilityRole="header">
          <Text variant="heading">{t('mobile.attendance.today.title')}</Text>
          <Text variant="caption">{t('mobile.attendance.today.body')}</Text>
        </View>
        {lessons.map((lesson) => {
          const times = formatTimes(lesson.startsAt, lesson.endsAt, lesson.timeZone, locale);
          const line = [lesson.subjectName, lesson.className].filter(Boolean).join(' · ');
          const state = lesson.taken ? t('mobile.attendance.today.taken') : lesson.state === 'SUBSTITUTED' ? t('mobile.attendance.today.covering') : t('mobile.attendance.today.take');
          return (
            <Pressable
              key={`${lesson.classId}-${lesson.slot}`}
              accessibilityRole="button"
              accessibilityLabel={t('mobile.attendance.today.lessonLabel', { slot: slotLabel(lesson.slot), lesson: line, times, state })}
              onPress={() => router.push({ pathname: '/class/[classId]/attendance', params: { classId: lesson.classId, slot: lesson.slot } })}
              style={{ flexDirection: 'row', alignItems: 'center', gap: spacing[3], minHeight: minTouchTarget + 8, padding: spacing[3], borderRadius: radii.xl, backgroundColor: colors.muted }}>
              <View style={{ flex: 1, gap: 2 }}>
                <Text variant="label">{`${slotLabel(lesson.slot)} · ${line}`}</Text>
                <Text variant="caption">{times}</Text>
              </View>
              <Text variant="caption" tone={lesson.taken ? 'default' : 'primary'}>
                {state}
              </Text>
              <SymbolView name={{ ios: 'chevron.right', android: 'chevron_right', web: 'chevron_right' } as SymbolViewProps['name']} size={16} tintColor={colors.mutedForeground} />
            </Pressable>
          );
        })}
      </View>
    </Card>
  );
}
