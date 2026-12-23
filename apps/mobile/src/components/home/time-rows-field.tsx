import { View } from 'react-native';
import { useTranslations } from 'use-intl';

import { QUARTER_MARKS, TIMES_MAX, minutesOf, startRow, type TimeProblem, type TimeRow } from '@/lib/home/rules';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { DateStepper } from '../absence/date-stepper';
import { ChoiceField } from '../tutor-directory/choice-field';
import { ChipSelect } from '../tutoring/chips';
import { Button, Text } from '../ui';

/**
 * One to five times, chosen on the person's own wall clock (no native picker: it would speak the phone's zone): a day with arrows,
 * a start from a list of quarter hours, a length from the lengths the API accepts. The zone is named above the rows; a row's own
 * problem is shown under it (never a number of the API). A new row starts on the earliest day the form offers.
 */
export function TimeRowsField({
  legend,
  hint,
  rows,
  onChange,
  lengths,
  zoneNote,
  firstDay,
  lastDay,
  minNoticeHours,
  problems,
  noTimes,
}: {
  legend: string;
  hint?: string | undefined;
  rows: readonly TimeRow[];
  onChange: (rows: TimeRow[]) => void;
  lengths: readonly number[];
  /** "Times are in your time zone: …", already worded. */
  zoneNote: string;
  firstDay: string;
  lastDay: string;
  minNoticeHours?: number | undefined;
  problems?: readonly (TimeProblem | null)[] | undefined;
  noTimes?: boolean | undefined;
}) {
  const t = useTranslations();
  const { colors, radiusRoles, spacing } = useAppTheme();
  const starts = QUARTER_MARKS.map((mark) => ({ value: mark, label: mark }));
  const set = (index: number, patch: Partial<TimeRow>) => onChange(rows.map((row, at) => (at === index ? { ...row, ...patch } : row)));
  const last = rows[rows.length - 1];

  return (
    <View style={{ gap: spacing[3] }}>
      <Text variant="heading">{legend}</Text>
      {hint ? <Text variant="caption">{hint}</Text> : null}
      <Text variant="caption">{zoneNote}</Text>
      {minNoticeHours ? <Text variant="caption">{t('mobile.home.form.notice', { hours: minNoticeHours })}</Text> : null}
      {rows.map((row, index) => {
        const problem = problems?.[index] ?? null;
        return (
          <View key={index} accessibilityLabel={t('mobile.home.form.timeRow', { n: index + 1 })} style={{ gap: spacing[2], padding: spacing[3], borderRadius: radiusRoles.card, borderWidth: 1, borderColor: problem ? colors.destructive : colors.border }}>
            <Text variant="label">{t('mobile.home.form.timeRow', { n: index + 1 })}</Text>
            <DateStepper label={t('mobile.home.form.date')} value={row.date || firstDay} min={firstDay} max={lastDay} onChange={(date) => set(index, { date })} />
            <ChoiceField label={t('mobile.home.form.start')} noneLabel={t('mobile.home.form.startChoose')} value={row.time} options={starts} onChange={(time) => set(index, { time, date: row.date || firstDay })} />
            <View style={{ gap: spacing[1] }}>
              <Text variant="label">{t('mobile.home.form.length')}</Text>
              <ChipSelect
                accessibilityLabel={t('mobile.home.form.length')}
                options={lengths.map((minutes) => ({ value: String(minutes), label: t('mobile.home.times.minutes', { minutes }) }))}
                selected={row.minutes ? [String(row.minutes)] : []}
                onChange={([next]) => {
                  if (next) set(index, { minutes: Number(next) });
                }}
              />
            </View>
            {problem ? (
              <Text variant="caption" tone="destructive" accessibilityRole="alert" accessibilityLiveRegion="polite">
                {t(`mobile.home.form.timeProblem.${problem}`, { hours: minNoticeHours ?? 0 })}
              </Text>
            ) : null}
            {rows.length > 1 ? <Button variant="ghost" label={t('mobile.home.form.removeTime', { n: index + 1 })} onPress={() => onChange(rows.filter((_, at) => at !== index))} /> : null}
          </View>
        );
      })}
      {noTimes ? (
        <Text variant="caption" tone="destructive" accessibilityRole="alert">
          {t('mobile.home.form.timesRequired')}
        </Text>
      ) : null}
      {rows.length < TIMES_MAX ? (
        <Button
          variant="secondary"
          label={t('mobile.home.form.addTime')}
          onPress={() => {
            // The next row starts on the day of the last one when it is valid, else on the earliest day.
            const date = last?.date && minutesOf(last.time) !== null ? last.date : firstDay;
            onChange([...rows, startRow(date, last?.minutes ?? lengths[0] ?? null)]);
          }}
        />
      ) : null}
    </View>
  );
}
