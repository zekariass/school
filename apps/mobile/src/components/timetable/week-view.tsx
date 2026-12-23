import { SymbolView, type SymbolViewProps } from 'expo-symbols';
import { Pressable, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { dateHeading, dateText } from '@/lib/calendar/labels';
import { usePreferences } from '@/lib/preferences/preferences-provider';
import { changedCount, dayColumns, type TimetableWeek } from '@/lib/timetable/lessons';
import { isSameWeek, weekWindow } from '@/lib/timetable/week';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { EmptyState, Notice, Tag, Text } from '../ui';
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
  const { colors, radiusRoles, borderWidths, spacing } = useAppTheme();
  const { calendar, locale } = usePreferences();
  const { from, to } = weekWindow(anchor);
  const days = dayColumns(from, to, week.lessons);
  const changes = changedCount(week.lessons);

  return (
    <View style={{ gap: spacing[4] }}>
      {changes > 0 ? (
        <Notice tone="warning" accessibilityRole="summary">
          {t('mobile.timetable.changes', { count: changes })}
        </Notice>
      ) : null}
      {week.truncated ? (
        <Notice tone="info">{t('mobile.timetable.truncated')}</Notice>
      ) : null}
      {week.lessons.length === 0 ? (
        <EmptyState icon={{ ios: 'calendar', android: 'calendar_month' }} title={emptyTitle} body={t('mobile.timetable.empty.body')} />
      ) : (
        days.map((day) => {
          const heading = dateHeading(day.date, calendar, locale);
          const isToday = day.date === today;
          return (
            <View key={day.date} style={{ gap: spacing[2] }}>
              <View style={{ flexDirection: 'row', alignItems: 'center', gap: spacing[2] }} accessible accessibilityRole="header" accessibilityLabel={isToday ? `${heading}. ${t('mobile.timetable.today')}` : heading}>
                <Text variant="heading" style={{ flexShrink: 1 }} accessibilityElementsHidden importantForAccessibility="no-hide-descendants">
                  {heading}
                </Text>
                {isToday ? <Tag label={t('mobile.timetable.today')} tone="primary" /> : null}
              </View>
              {day.lessons.length === 0 ? (
                <Text variant="caption">{t('mobile.timetable.noLessonsDay')}</Text>
              ) : (
                <View style={{ backgroundColor: colors.card, borderRadius: radiusRoles.card, borderWidth: borderWidths.hairline, borderColor: colors.border, overflow: 'hidden' }}>
                  {day.lessons.map((lesson, index) => (
                    <LessonRow key={lesson.id} lesson={lesson} showClass={showClass} displayZone={displayZone} first={index === 0} />
                  ))}
                </View>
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
  const { colors, minTouchTarget, radiusRoles, borderWidths, spacing } = useAppTheme();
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
        style={{ width: 40, height: 40, borderRadius: radiusRoles.control, alignItems: 'center', justifyContent: 'center', backgroundColor: colors.raised }}>
        <SymbolView name={icon(previous ? 'chevron.left' : 'chevron.right', previous ? 'chevron_left' : 'chevron_right')} size={22} tintColor={colors.brand} />
      </Pressable>
    );
  };
  return (
    <View style={{ gap: spacing[2] }}>
      <View
        accessibilityRole="toolbar"
        accessibilityLabel={t('mobile.timetable.nav.label')}
        style={{ flexDirection: 'row', alignItems: 'center', gap: spacing[2], padding: spacing[1], borderRadius: radiusRoles.card, borderWidth: borderWidths.hairline, borderColor: colors.border, backgroundColor: colors.card }}>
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
