import { SymbolView, type SymbolViewProps } from 'expo-symbols';
import { Pressable, ScrollView, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { Text } from '@/components/ui';
import { addDays, canGoEarlier, canGoLater } from '@/lib/attendance/dates';
import { formatTimes } from '@/lib/attendance/period-time';
import type { RollPeriod } from '@/lib/attendance/roll-model';
import { usePreferences } from '@/lib/preferences/preferences-provider';
import { useFormatCivilDate } from '@/lib/calendar/use-format-instant';
import { useAppTheme } from '@/lib/theme/theme-provider';

export interface DateSwitcherProps {
  /** The roll's school-local date. */
  date: string;
  /** The school's today (from the school's zone, not the phone's). */
  today: string;
  onDate: (date: string) => void;
  /** The roll-call switcher; left out for screens that have none (the staff roll). */
  slots?: readonly string[];
  slot?: string;
  onSlot?: (slot: string) => void;
  /** The day's lessons of a published timetable: a period chip then names its subject and times (in `timeZone`). */
  periods?: readonly RollPeriod[];
  timeZone?: string;
  /** How far the day arrows go (default: the student roll's window). */
  window?: { canGoEarlier: (date: string, today: string) => boolean; canGoLater: (date: string, today: string) => boolean };
}

/** "Wednesday 25 November, today": the day arrows stop at what the API allows (never the future). */
export function DateSwitcher({ date, today, onDate, slots = [], slot, onSlot, periods = [], timeZone, window: bounds }: DateSwitcherProps) {
  const t = useTranslations();
  const { locale } = usePreferences();
  const { colors, radii, spacing, minTouchTarget } = useAppTheme();
  const format = useFormatCivilDate();
  const slotLabel = useSlotLabel();
  const earlier = (bounds?.canGoEarlier ?? canGoEarlier)(date, today);
  const later = (bounds?.canGoLater ?? canGoLater)(date, today);

  return (
    <View style={{ gap: spacing[2] }}>
      <View style={{ flexDirection: 'row', alignItems: 'center', gap: spacing[2] }}>
        <Arrow label={t('mobile.attendance.date.previous')} symbol="chevron.left" material="chevron_left" enabled={earlier} onPress={() => onDate(addDays(date, -1))} />
        <View style={{ flex: 1, alignItems: 'center' }} accessible accessibilityRole="header" accessibilityLabel={date === today ? t('mobile.attendance.date.todayLabel', { date: format(date) }) : format(date)}>
          <Text variant="heading" numberOfLines={2} style={{ textAlign: 'center' }}>
            {format(date)}
          </Text>
          {date === today ? <Text variant="caption">{t('mobile.attendance.date.today')}</Text> : null}
        </View>
        <Arrow label={t('mobile.attendance.date.next')} symbol="chevron.right" material="chevron_right" enabled={later} onPress={() => onDate(addDays(date, 1))} />
      </View>
      {date !== today ? (
        <Pressable
          accessibilityRole="button"
          onPress={() => onDate(today)}
          style={{ alignSelf: 'center', minHeight: minTouchTarget, justifyContent: 'center', paddingHorizontal: spacing[3] }}>
          <Text variant="label" tone="primary">
            {t('mobile.attendance.date.backToToday')}
          </Text>
        </Pressable>
      ) : null}
      {slots.length > 1 && slot !== undefined && onSlot ? (
        <ScrollView horizontal showsHorizontalScrollIndicator={false} contentContainerStyle={{ gap: spacing[2] }} accessibilityRole="radiogroup" accessibilityLabel={t('mobile.attendance.slot.label')}>
          {slots.map((value) => {
            const lesson = periods.find((period) => period.slot === value);
            const on = value === slot;
            const detail = lesson ? [lesson.subjectName, timeZone ? formatTimes(lesson.startsAt, lesson.endsAt, timeZone, locale) : ''].filter(Boolean).join(' · ') : '';
            return (
              <Pressable
                key={value}
                accessibilityRole="radio"
                accessibilityState={{ selected: on }}
                accessibilityLabel={detail ? t('mobile.attendance.slot.withLesson', { slot: slotLabel(value), detail }) : slotLabel(value)}
                onPress={() => onSlot(value)}
                style={{
                  minHeight: minTouchTarget,
                  justifyContent: 'center',
                  paddingHorizontal: spacing[4],
                  borderRadius: radii.full,
                  backgroundColor: on ? colors.primary : colors.muted,
                }}>
                <Text variant="label" style={{ color: on ? colors.primaryForeground : colors.foreground }}>
                  {slotLabel(value)}
                </Text>
                {detail ? (
                  <Text dense variant="caption" style={{ color: on ? colors.primaryForeground : colors.mutedForeground }}>
                    {detail}
                  </Text>
                ) : null}
              </Pressable>
            );
          })}
        </ScrollView>
      ) : null}
    </View>
  );
}

/** DAY, AM, PM and P1..P8 in words. */
export function useSlotLabel(): (slot: string) => string {
  const t = useTranslations();
  return (slot) => {
    if (slot === 'DAY') return t('mobile.attendance.slot.DAY');
    if (slot === 'AM') return t('mobile.attendance.slot.AM');
    if (slot === 'PM') return t('mobile.attendance.slot.PM');
    const period = /^P([1-8])$/.exec(slot);
    return period ? t('mobile.attendance.slot.period', { number: period[1]! }) : slot;
  };
}

function Arrow({ label, symbol, material, enabled, onPress }: { label: string; symbol: string; material: string; enabled: boolean; onPress: () => void }) {
  const { colors, minTouchTarget } = useAppTheme();
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={label}
      accessibilityState={{ disabled: !enabled }}
      disabled={!enabled}
      hitSlop={4}
      onPress={onPress}
      style={{ width: minTouchTarget + 8, height: minTouchTarget + 8, alignItems: 'center', justifyContent: 'center', opacity: enabled ? 1 : 0.3 }}>
      <SymbolView name={{ ios: symbol, android: material, web: material } as SymbolViewProps['name']} size={26} tintColor={colors.primary} />
    </Pressable>
  );
}
