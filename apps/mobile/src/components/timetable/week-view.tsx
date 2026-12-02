import { SymbolView, type SymbolViewProps } from 'expo-symbols';
import { Pressable, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { dateHeading, dateText } from '@/lib/calendar/labels';
import { usePreferences } from '@/lib/preferences/preferences-provider';
import { changedCount, dayColumns, type TimetableWeek } from '@/lib/timetable/lessons';
import { isSameWeek, weekWindow } from '@/lib/timetable/week';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Card, Text } from '../ui';
import { LessonRow } from './lesson-row';

const icon = (ios: string, android: string) => ({ ios, android, web: android }) as SymbolViewProps['name'];

/**
 * The week of lessons the API returned, day by day (Monday to Friday, and Saturday or Sunday when they hold a lesson). Only what
 * the API sent is arranged: nothing is filtered or derived. "Today" is the school's today (`today`), never the phone's.
 */
export function WeekView({
  week,
  anchor,
  today,
  displayZone,
  showClass,
  emptyTitle,
}: {
  week: TimetableWeek;
  anchor: string;
  today: string;
  displayZone: string | null;
  showClass: boolean;
  emptyTitle: string;
}) {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const { calendar, locale } = usePreferences();
  const { from, to } = weekWindow(anchor);
  const days = dayColumns(from, to, week.lessons);
  const changes = changedCount(week.lessons);

  return (
    <View style={{ gap: spacing[4] }}>
      {changes > 0 ? (
        <Card accessibilityRole="summary">
          <View style={{ flexDirection: 'row', alignItems: 'center', gap: spacing[2] }}>
            <View accessibilityElementsHidden importantForAccessibility="no-hide-descendants">
              <SymbolView name={icon('exclamationmark.circle.fill', 'error')} size={20} tintColor={colors.warning} />
            </View>
            <Text variant="label" style={{ flex: 1 }}>
              {t('mobile.timetable.changes', { count: changes })}
            </Text>
          </View>
        </Card>
      ) : null}
      {week.truncated ? (
        <Card>
          <Text>{t('mobile.timetable.truncated')}</Text>
        </Card>
      ) : null}
      {week.lessons.length === 0 ? (
        <Card accessibilityRole="summary">
          <Text variant="heading">{emptyTitle}</Text>
          <Text tone="muted">{t('mobile.timetable.empty.body')}</Text>
        </Card>
      ) : (
        days.map((day) => {
          const heading = dateHeading(day.date, calendar, locale);
          const isToday = day.date === today;
          return (
            <View key={day.date} style={{ gap: spacing[2] }}>
              <Text variant="heading" style={{ fontSize: 17, lineHeight: 24 }} accessibilityLabel={isToday ? `${heading}. ${t('mobile.timetable.today')}` : heading}>
                {heading}
                {isToday ? ` · ${t('mobile.timetable.today')}` : ''}
              </Text>
              {day.lessons.length === 0 ? (
                <Text variant="caption">{t('mobile.timetable.noLessonsDay')}</Text>
              ) : (
                day.lessons.map((lesson) => <LessonRow key={lesson.id} lesson={lesson} showClass={showClass} displayZone={displayZone} />)
              )}
            </View>
          );
        })
      )}
    </View>
  );
}

/** The week's arrows and range, with a shortcut back to this week. The range is written in the person's calendar. */
export function WeekNav({ anchor, today, onShift, onToday }: { anchor: string; today: string; onShift: (weeks: number) => void; onToday: () => void }) {
  const t = useTranslations();
  const { colors, minTouchTarget, radii, spacing } = useAppTheme();
  const { calendar, locale } = usePreferences();
  const { from, to } = weekWindow(anchor);
  const range = t('mobile.timetable.range', { from: dateText(from, calendar, locale), to: dateText(to, calendar, locale) });
  const arrow = (direction: 'previous' | 'next') => {
    const previous = direction === 'previous';
    return (
      <Pressable
        accessibilityRole="button"
        accessibilityLabel={previous ? t('mobile.timetable.nav.previous') : t('mobile.timetable.nav.next')}
        onPress={() => onShift(previous ? -1 : 1)}
        hitSlop={6}
        style={{ width: minTouchTarget, height: minTouchTarget, borderRadius: radii.full, alignItems: 'center', justifyContent: 'center', backgroundColor: colors.muted }}>
        <SymbolView name={icon(previous ? 'chevron.left' : 'chevron.right', previous ? 'chevron_left' : 'chevron_right')} size={22} tintColor={colors.primary} />
      </Pressable>
    );
  };
  return (
    <View style={{ gap: spacing[2] }}>
      <View accessibilityRole="toolbar" accessibilityLabel={t('mobile.timetable.nav.label')} style={{ flexDirection: 'row', alignItems: 'center', gap: spacing[2] }}>
        {arrow('previous')}
        <Text variant="label" style={{ flex: 1, textAlign: 'center' }}>
          {range}
        </Text>
        {arrow('next')}
      </View>
      {isSameWeek(anchor, today) ? null : (
        <Pressable
          accessibilityRole="button"
          accessibilityLabel={t('mobile.timetable.nav.thisWeek')}
          onPress={onToday}
          style={{ minHeight: minTouchTarget, alignItems: 'center', justifyContent: 'center' }}>
          <Text variant="label" tone="primary">
            {t('mobile.timetable.nav.thisWeek')}
          </Text>
        </Pressable>
      )}
    </View>
  );
}
