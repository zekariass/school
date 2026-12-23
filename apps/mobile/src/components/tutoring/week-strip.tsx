import { SymbolView, type SymbolViewProps } from 'expo-symbols';
import { Pressable, View } from 'react-native';
import { useTranslations } from 'use-intl';

import type { IsoDate } from '@/lib/calendar/civil';
import { useFormatCivilDate } from '@/lib/calendar/use-format-instant';
import { dayParts, type WeekLimits } from '@/lib/tutoring/week';
import { useAppTheme } from '@/lib/theme/theme-provider';
import { usePreferences } from '@/lib/preferences/preferences-provider';

import { Text } from '../ui';

/**
 * The week strip of the booking sheet: seven days with arrows to the week before and after. A day is chosen by tapping it (the
 * chosen one is filled, the ones with nothing free are dimmed and cannot be chosen, the past ones are dimmed too). A day is named for
 * screen readers by its whole date (weekday, number and month, in the person's calendar), not only the two numbers on screen.
 */
export function WeekStrip({
  days,
  today,
  selected,
  hasSlots,
  limits,
  onSelect,
  onPrevious,
  onNext,
}: {
  days: readonly IsoDate[];
  today: IsoDate;
  selected: IsoDate | null;
  /** Whether a day has a free time (while the times are still loading every day of the strip is allowed). */
  hasSlots: (day: IsoDate) => boolean;
  limits: WeekLimits;
  onSelect: (day: IsoDate) => void;
  onPrevious: () => void;
  onNext: () => void;
}) {
  const t = useTranslations();
  const { locale, calendar } = usePreferences();
  const { colors, radiusRoles, borderWidths, spacing, minTouchTarget } = useAppTheme();
  const formatDay = useFormatCivilDate();

  const arrow = (ios: string, android: string, label: string, enabled: boolean, onPress: () => void) => (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={label}
      accessibilityState={{ disabled: !enabled }}
      disabled={!enabled}
      onPress={onPress}
      hitSlop={4}
      style={{ width: minTouchTarget, height: minTouchTarget, alignItems: 'center', justifyContent: 'center', opacity: enabled ? 1 : 0.3 }}>
      <SymbolView name={{ ios, android, web: android } as SymbolViewProps['name']} size={20} tintColor={colors.brand} />
    </Pressable>
  );

  return (
    <View style={{ flexDirection: 'row', alignItems: 'center', backgroundColor: colors.raised, borderRadius: radiusRoles.control, borderWidth: borderWidths.control, borderColor: colors.borderStrong, paddingVertical: spacing[2] }}>
      {arrow('chevron.left', 'chevron_left', t('mobile.tutoring.book.earlierWeek'), limits.canGoBack, onPrevious)}
      <View style={{ flex: 1, flexDirection: 'row', justifyContent: 'space-between' }}>
        {days.map((day) => {
          const { weekday, number } = dayParts(day, locale, calendar);
          const enabled = day >= today && hasSlots(day);
          const on = day === selected;
          return (
            <Pressable
              key={day}
              accessibilityRole="button"
              accessibilityLabel={formatDay(day)}
              accessibilityState={{ selected: on, disabled: !enabled }}
              disabled={!enabled}
              onPress={() => onSelect(day)}
              hitSlop={{ top: 6, bottom: 6 }}
              style={{ flex: 1, alignItems: 'center', gap: 2, paddingVertical: 2, opacity: enabled ? 1 : 0.4 }}>
              <Text dense variant="caption">
                {weekday}
              </Text>
              <View style={{ width: 34, height: 34, borderRadius: 17, alignItems: 'center', justifyContent: 'center', backgroundColor: on ? colors.primary : 'transparent', borderWidth: enabled && !on ? 1 : 0, borderColor: colors.border }}>
                <Text dense variant="label" style={{ color: on ? colors.primaryForeground : colors.foreground }}>
                  {number}
                </Text>
              </View>
            </Pressable>
          );
        })}
      </View>
      {arrow('chevron.right', 'chevron_right', t('mobile.tutoring.book.laterWeek'), limits.canGoForward, onNext)}
    </View>
  );
}
