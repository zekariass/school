import { useMutation, useQueryClient } from '@tanstack/react-query';
import { randomUUID } from 'expo-crypto';
import { useRef, useState } from 'react';
import { ActivityIndicator, Alert, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { addDays } from '@/lib/calendar/civil';
import { useFormatCivilDate } from '@/lib/calendar/use-format-instant';
import { dateIn } from '@/lib/calendar/zone';
import { useDisplayZone } from '@/lib/country/place';
import { TIME_MARKS, clockTime } from '@/lib/tutor-directory/model';
import { attemptFor, type Attempt } from '@/lib/tutoring/attempt';
import { TIME_OFF_PROBLEM_LABEL } from '@/lib/tutoring/labels';
import { timeOffKey } from '@/lib/tutoring/keys';
import { useTimeOff } from '@/lib/tutoring/queries';
import { addTimeOff, deleteTimeOff } from '@/lib/tutoring/requests';
import { timeOffBody, timeOffProblem, type TimeOffDraft } from '@/lib/tutoring/service-form';
import type { TimeOff } from '@/lib/tutoring/types';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { DateStepper } from '../absence/date-stepper';
import { ProblemBanner } from '../problem-banner';
import { ChoiceField } from '../tutor-directory/choice-field';
import { Failure, NeedsConnection } from '../tutor-directory/states';
import { ChipSelect } from '../tutoring/chips';
import { Button, Card, EmptyState, Text } from '../ui';

/**
 * Time off: days (or one day's hours) when nobody can book the tutor. A range is picked with day steppers in the tutor's own zone
 * (a native picker would speak the phone's); no reason is asked or stored. The API's refusal is shown in its own words.
 */
export function TimeOffView() {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const list = useTimeOff();
  const retry = () => void list.refetch();
  if (list.isError) return <Failure error={list.error} fallback={t('mobile.tutorServices.timeOff.loadFailed')} onRetry={retry} />;
  if (!list.data) return list.fetchStatus === 'paused' ? <NeedsConnection onRetry={retry} /> : <ActivityIndicator color={colors.primary} />;
  const items = list.data.items ?? [];
  return (
    <View style={{ gap: spacing[4] }}>
      <Text>{t('mobile.tutorServices.timeOff.intro')}</Text>
      <AddTimeOff />
      {items.length === 0 ? <EmptyState icon={{ ios: 'calendar', android: 'event' }} title={t('mobile.tutorServices.timeOff.emptyTitle')} body={t('mobile.tutorServices.timeOff.emptyBody')} /> : null}
      {items.map((item) => (
        <TimeOffRow key={item.id} item={item} />
      ))}
    </View>
  );
}

function AddTimeOff() {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const client = useQueryClient();
  const zone = useDisplayZone();
  const [now] = useState(() => Date.now());
  const today = dateIn(now, zone);
  const last = addDays(today, 366);
  const [draft, setDraft] = useState<TimeOffDraft>({ startsOn: today, endsOn: today, startTime: '', endTime: '' });
  const [hours, setHours] = useState(false);
  const attempt = useRef<Attempt | null>(null);
  const times = TIME_MARKS.map((mark) => ({ value: mark, label: mark }));
  const problem = timeOffProblem(draft, today);
  const add = useMutation({
    gcTime: 0,
    mutationFn: () => {
      const body = timeOffBody(draft);
      attempt.current = attemptFor(attempt.current, body, randomUUID);
      return addTimeOff(body, attempt.current.key);
    },
    onSuccess: () => {
      attempt.current = null;
      void client.invalidateQueries({ queryKey: timeOffKey });
      setDraft({ startsOn: today, endsOn: today, startTime: '', endTime: '' });
      setHours(false);
    },
  });
  const set = (patch: Partial<TimeOffDraft>) => {
    setDraft((current) => {
      const next = { ...current, ...patch };
      // the end never falls before the start; for one day's hours both ends are the same day
      if (patch.startsOn && (hours || next.endsOn < next.startsOn)) next.endsOn = next.startsOn;
      return next;
    });
    add.reset();
  };

  return (
    <Card>
      <Text variant="heading">{t('mobile.tutorServices.timeOff.add')}</Text>
      <DateStepper label={t('mobile.tutorServices.timeOff.from')} value={draft.startsOn} min={today} max={last} onChange={(startsOn) => set({ startsOn })} />
      {hours ? null : <DateStepper label={t('mobile.tutorServices.timeOff.to')} value={draft.endsOn} min={draft.startsOn} max={last} onChange={(endsOn) => set({ endsOn })} />}
      <View style={{ gap: spacing[2] }}>
        <ChipSelect
          multiple
          accessibilityLabel={t('mobile.tutorServices.timeOff.someHours')}
          options={[{ value: 'hours', label: t('mobile.tutorServices.timeOff.someHours') }]}
          selected={hours ? ['hours'] : []}
          onChange={(next) => {
            const on = next.length > 0;
            setHours(on);
            setDraft((current) => ({ ...current, endsOn: on ? current.startsOn : current.endsOn, startTime: on ? current.startTime : '', endTime: on ? current.endTime : '' }));
          }}
        />
        {hours ? (
          <>
            <ChoiceField label={t('mobile.tutorServices.timeOff.startTime')} value={draft.startTime} options={times} onChange={(startTime) => set({ startTime })} />
            <ChoiceField label={t('mobile.tutorServices.timeOff.endTime')} value={draft.endTime} options={times} onChange={(endTime) => set({ endTime })} />
            <Text variant="caption">{t('mobile.tutorServices.timeOff.zoneNote')}</Text>
          </>
        ) : null}
      </View>
      {problem ? (
        <Text variant="caption" tone="destructive" accessibilityRole="alert">
          {t(TIME_OFF_PROBLEM_LABEL[problem])}
        </Text>
      ) : null}
      {add.isError ? <ProblemBanner error={add.error} fallbackTitle={t('mobile.tutorServices.timeOff.failed')} fallbackBody={t('mobile.tutorDirectory.tryAgain')} /> : null}
      <Button label={t('mobile.tutorServices.timeOff.addButton')} disabled={problem !== null} loading={add.isPending} onPress={() => add.mutate()} />
    </Card>
  );
}

function TimeOffRow({ item }: { item: TimeOff }) {
  const t = useTranslations();
  const client = useQueryClient();
  const format = useFormatCivilDate();
  const remove = useMutation({
    gcTime: 0,
    mutationFn: () => deleteTimeOff(item.id!),
    onSuccess: () => void client.invalidateQueries({ queryKey: timeOffKey }),
  });
  const days = item.startsOn === item.endsOn ? format(item.startsOn ?? '') : t('mobile.tutorServices.timeOff.range', { from: format(item.startsOn ?? ''), to: format(item.endsOn ?? '') });
  const hours = item.startTime && item.endTime ? `${clockTime(item.startTime)} – ${clockTime(item.endTime)}` : null;

  function confirm() {
    Alert.alert(t('mobile.tutorServices.timeOff.removeTitle'), t('mobile.tutorServices.timeOff.removeBody'), [
      { text: t('common.cancel'), style: 'cancel' },
      { text: t('common.delete'), style: 'destructive', onPress: () => remove.mutate() },
    ]);
  }

  return (
    <Card>
      <Text variant="label">{days}</Text>
      {hours ? <Text>{hours}</Text> : <Text variant="caption">{t('mobile.tutorServices.timeOff.wholeDays')}</Text>}
      {remove.isError ? <ProblemBanner error={remove.error} fallbackTitle={t('mobile.tutorServices.timeOff.failed')} fallbackBody={t('mobile.tutorDirectory.tryAgain')} /> : null}
      <Button variant="destructive" label={t('common.delete')} loading={remove.isPending} onPress={confirm} />
    </Card>
  );
}
