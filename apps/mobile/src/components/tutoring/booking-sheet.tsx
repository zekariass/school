import { router } from 'expo-router';
import { useState } from 'react';
import { ActivityIndicator, Pressable, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { addDays } from '@/lib/calendar/civil';
import { useFormatCivilDate } from '@/lib/calendar/use-format-instant';
import { usePlace } from '@/lib/country/place';
import { formatMoney } from '@/lib/fees/money';
import { bookingParams } from '@/lib/lessons/rules';
import { usePreferences } from '@/lib/preferences/preferences-provider';
import type { DirectoryProfile, ProfileService } from '@/lib/tutor-directory/types';
import { onlineServices } from '@/lib/home/services';
import { bookingBlock, defaultService, pricesByLength, serviceKind } from '@/lib/tutoring/lessons';
import { BLOCK_LABEL, KIND_LABEL, PART_LABEL } from '@/lib/tutoring/labels';
import { useSlots } from '@/lib/tutoring/queries';
import { dayStart } from '@/lib/calendar/zone';
import { dayIn, deviceZone, firstDayWithSlots, groupByDay, groupByPartOfDay, previousStart, showsTutorZone, slotClock, weekDays, weekLimits, weekWindow, zoneNote } from '@/lib/tutoring/week';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Failure } from '../tutor-directory/states';
import { Button, Sheet, Text } from '../ui';

import { ChipSelect } from './chips';
import { MessageTutorButton } from './message-tutor-button';
import { WeekStrip } from './week-strip';

/**
 * The booking sheet: the service and the lesson length, a week strip, the free times of the chosen day in the viewer's zone (the
 * zone named, the tutor's own mentioned when it differs) and Continue. **Continue is on only when the API says the service can be
 * booked (`canBook`) and a time is chosen**: it closes the sheet and opens the confirm screen (M46), with two ids, the chosen start
 * and the length in the route and nothing else. Otherwise the sheet says why (this tutor can't be booked yet, or choose a time) and
 * still offers "Message tutor". Free times are not even asked for while the API says the service cannot be booked.
 */
export function BookingSheet({ profile, onClose }: { profile: DirectoryProfile; onClose: () => void }) {
  const t = useTranslations();
  const { locale } = usePreferences();
  const { colors, radiusRoles, controlHeights, minTouchTarget, spacing } = useAppTheme();
  const place = usePlace();
  const formatDay = useFormatCivilDate();
  const zone = place?.timeZone ?? deviceZone();
  const services = onlineServices(profile.services);
  const [serviceId, setServiceId] = useState<string | undefined>(() => defaultService(services)?.id);
  const service: ProfileService | undefined = services.find((candidate) => candidate.id === serviceId) ?? services[0];
  const prices = pricesByLength(service?.prices);
  const [length, setLength] = useState<number | undefined>(undefined);
  const duration = prices.find((price) => price.durationMinutes === length)?.durationMinutes ?? prices[0]?.durationMinutes;
  const [now] = useState(() => Date.now());
  const today = dayIn(now, zone);
  const [start, setStart] = useState(today);
  const [chosenDay, setChosenDay] = useState<string | null>(null);
  const [chosenSlot, setChosenSlot] = useState<string | null>(null);
  const block = bookingBlock(service);
  const canAsk = service?.canBook === true;
  const span = weekWindow(start, zone);
  const slots = useSlots({ tutorId: profile.tutorId ?? '', serviceId: service?.id, duration, from: span.from, to: span.to, enabled: canAsk && !!profile.tutorId });
  const days = weekDays(start);
  const byDay = groupByDay(slots.data?.slots, zone);
  const day = chosenDay && days.includes(chosenDay) ? chosenDay : firstDayWithSlots(byDay, days);
  const limits = weekLimits(start, today, service?.bookingHorizonDays);
  const dayTimes = day ? (byDay.get(day) ?? []) : [];
  const tutorZone = slots.data?.timeZone;
  // The zones are named as they are on the week shown (a clock change between today and then moves an offset).
  const shownAt = dayStart(day ?? start, zone);
  const loaded = slots.data !== undefined;

  // One line for the footer: the chosen day and time in the viewer's zone, and the length.
  const summary =
    chosenSlot && duration !== undefined
      ? t('mobile.tutoring.book.summary', { day: formatDay(dayIn(chosenSlot, zone)), time: slotClock(chosenSlot, zone, locale), minutes: duration })
      : '';
  const canContinue = block === null && !!chosenSlot && !!service?.id && !!profile.tutorId && duration !== undefined;
  const goToConfirm = () => {
    if (!canContinue || !chosenSlot || !service?.id || !profile.tutorId || duration === undefined) return;
    const params = bookingParams({ tutorId: profile.tutorId, serviceId: service.id, startsAt: chosenSlot, durationMinutes: duration });
    onClose();
    router.push({ pathname: '/tutor-directory/book/[tutorId]/[serviceId]', params });
  };

  const moveTo = (next: string) => {
    setStart(next);
    setChosenDay(null);
    setChosenSlot(null);
  };

  return (
    <Sheet
      visible
      title={t('mobile.tutoring.book.title')}
      onClose={onClose}
      footer={
        <>
          <Text variant={block || !chosenSlot ? 'caption' : 'label'} accessibilityRole="summary">
            {block ? t(BLOCK_LABEL[block]) : !chosenSlot ? t('mobile.tutoring.book.chooseTime') : summary}
          </Text>
          <Button label={t('common.continue')} disabled={!canContinue} onPress={goToConfirm} />
        </>
      }>
      {services.length > 1 ? (
        <View style={{ gap: spacing[2] }}>
          <Text variant="label">{t('mobile.tutoring.book.lesson')}</Text>
          <ChipSelect
            accessibilityLabel={t('mobile.tutoring.book.lesson')}
            options={services.flatMap((candidate) => (candidate.id ? [{ value: candidate.id, label: t(KIND_LABEL[serviceKind(candidate)]) }] : []))}
            selected={service?.id ? [service.id] : []}
            onChange={([next]) => {
              setServiceId(next);
              setLength(undefined);
              setChosenDay(null);
              setChosenSlot(null);
            }}
          />
        </View>
      ) : service ? (
        <Text variant="label">{t(KIND_LABEL[serviceKind(service)])}</Text>
      ) : null}

      {prices.length > 0 ? (
        <View style={{ gap: spacing[2] }}>
          <Text variant="label">{t('mobile.tutoring.book.length')}</Text>
          <ChipSelect
            accessibilityLabel={t('mobile.tutoring.book.length')}
            options={prices.flatMap((price) =>
              price.durationMinutes === undefined
                ? []
                : [
                    {
                      value: String(price.durationMinutes),
                      label:
                        price.priceMinor !== undefined && price.currencyCode
                          ? t('mobile.tutoring.book.lengthPrice', { minutes: price.durationMinutes, amount: formatMoney(price.priceMinor, price.currencyCode, locale) })
                          : t('mobile.tutoring.filters.lengthMinutes', { minutes: price.durationMinutes }),
                    },
                  ],
            )}
            selected={duration !== undefined ? [String(duration)] : []}
            onChange={([next]) => {
              if (next) {
                setLength(Number(next));
                setChosenDay(null);
                setChosenSlot(null);
              }
            }}
          />
        </View>
      ) : null}

      {canAsk ? (
        <>
          <WeekStrip
            days={days}
            today={today}
            selected={day}
            hasSlots={(candidate) => !loaded || (byDay.get(candidate)?.length ?? 0) > 0}
            limits={limits}
            onSelect={(next) => {
              setChosenDay(next);
              setChosenSlot(null);
            }}
            onPrevious={() => moveTo(previousStart(start, today))}
            onNext={() => moveTo(addDays(start, 7))}
          />
          {slots.isError ? <Failure error={slots.error} fallback={t('mobile.tutoring.book.loadFailed')} onRetry={() => void slots.refetch()} /> : null}
          {slots.isPending && slots.fetchStatus !== 'idle' ? <ActivityIndicator color={colors.primary} /> : null}
          {loaded && dayTimes.length === 0 ? (
            <Text tone="muted" accessibilityRole="summary">
              {t('mobile.tutoring.book.noSlots')}
            </Text>
          ) : null}
          {day && dayTimes.length > 0 ? (
            <View style={{ gap: spacing[2] }}>
              <Text variant="label">{formatDay(day)}</Text>
              <View accessibilityRole="radiogroup" accessibilityLabel={formatDay(day)} style={{ gap: spacing[3] }}>
                {groupByPartOfDay(dayTimes, zone).map((group) => (
                  <View key={group.part} style={{ gap: spacing[2] }}>
                    <Text variant="caption">{t(PART_LABEL[group.part])}</Text>
                    <View style={{ flexDirection: 'row', flexWrap: 'wrap', gap: spacing[2] }}>
                      {group.slots.map((slot) => {
                        const on = slot.startsAt === chosenSlot;
                        const clock = slotClock(slot.startsAt ?? '', zone, locale);
                        return (
                          <Pressable
                            key={slot.startsAt}
                            accessibilityRole="radio"
                            accessibilityLabel={clock}
                            accessibilityState={{ selected: on }}
                            onPress={() => setChosenSlot(slot.startsAt ?? null)}
                            hitSlop={Math.max(0, Math.ceil((minTouchTarget - controlHeights.dense) / 2))}
                            style={{ minHeight: controlHeights.dense, minWidth: 72, alignItems: 'center', justifyContent: 'center', paddingHorizontal: spacing[3], borderRadius: radiusRoles.control, borderWidth: on ? 2 : 1.5, borderColor: on ? colors.primary : colors.input, backgroundColor: on ? colors.primary : colors.raised }}>
                            <Text variant="label" style={{ color: on ? colors.primaryForeground : colors.foreground }}>
                              {clock}
                            </Text>
                          </Pressable>
                        );
                      })}
                    </View>
                  </View>
                ))}
              </View>
            </View>
          ) : null}
          <Text variant="caption">{t('mobile.tutoring.book.zone', { zone: zoneNote(zone, shownAt) })}</Text>
          {showsTutorZone(zone, tutorZone, shownAt) && tutorZone ? <Text variant="caption">{t('mobile.tutoring.book.tutorZone', { zone: zoneNote(tutorZone, shownAt) })}</Text> : null}
        </>
      ) : null}

      <MessageTutorButton tutorId={profile.tutorId} accepting={profile.settings?.acceptingLearners} onBeforeNavigate={onClose} />
    </Sheet>
  );
}
