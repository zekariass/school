import { useMutation, useQueryClient } from '@tanstack/react-query';
import { randomUUID } from 'expo-crypto';
import { useRef, useState } from 'react';
import { View } from 'react-native';
import { useTranslations } from 'use-intl';

import { useAnnounce } from '@/lib/a11y/use-announce';
import { formatMoney } from '@/lib/fees/money';
import { usePreferences } from '@/lib/preferences/preferences-provider';
import { AGE_LABEL } from '@/lib/tutor-directory/labels';
import { localName } from '@/lib/tutor-directory/model';
import type { DeliveryChoice } from '@/lib/tutor-directory/types';
import { attemptFor, type Attempt } from '@/lib/tutoring/attempt';
import { AGE_GROUPS, MEDIA_LABEL, SERVICE_PROBLEM_LABEL } from '@/lib/tutoring/labels';
import { ownServicesKey } from '@/lib/tutoring/keys';
import { createService, updateService } from '@/lib/tutoring/requests';
import {
  SERVICE_LIMITS,
  createBody,
  draftOf,
  floorFor,
  isValid,
  newDraft,
  priceProblemOf,
  serviceProblems,
  updateBody,
  type ServiceDraft,
} from '@/lib/tutoring/service-form';
import type { OwnProfile, ServiceView, ServicesView } from '@/lib/tutoring/types';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { ProblemBanner } from '../problem-banner';
import { ChipSelect } from '../tutoring/chips';
import { Button, Sheet, Text, TextField } from '../ui';

type Mode = DeliveryChoice;

/**
 * Offer a service or change one. Subjects and places come from the tutor's own profile (set up on the website). The price floor
 * the API announced is shown beside each online length and checked before saving; the API's own refusal (`tutoring.price_below_floor`
 * with the floor, `tutoring.fx_rate_missing`) is shown inline, in its words, with the amount in the tutor's currency. The
 * description and the travel note are reviewed by the platform before families read them. What is typed lives in this sheet's state
 * only; a retry of the same unchanged new service keeps its `Idempotency-Key`.
 */
export function ServiceSheet({
  service,
  mode,
  view,
  profile,
  digits,
  onClose,
}: {
  service: ServiceView | null;
  mode: Mode;
  view: ServicesView;
  profile: OwnProfile | undefined;
  digits: number;
  onClose: () => void;
}) {
  const t = useTranslations();
  const { locale } = usePreferences();
  const { spacing } = useAppTheme();
  const client = useQueryClient();
  const currency = view.currencyCode;
  const [draft, setDraft] = useState<ServiceDraft>(() => (service ? draftOf(service, view.durations, currency, digits) : newDraft(mode, view.durations)));
  const [tried, setTried] = useState(false);
  const attempt = useRef<Attempt | null>(null);
  const problems = serviceProblems(draft, digits, view.floors);
  const subjects = (profile?.subjects ?? []).flatMap((subject) => (subject.id ? [{ value: subject.id, label: subject.subjectName ?? '' }] : []));
  const places = (profile?.locations ?? []).flatMap((place) =>
    place.id ? [{ value: place.id, label: [place.neighbourhood, localName(place.area?.name, locale)].filter(Boolean).join(', ') || place.id }] : [],
  );
  const money = (minor: number) => (currency ? formatMoney(minor, currency, locale, { [currency]: digits }) : String(minor));

  const save = useMutation({
    gcTime: 0,
    mutationFn: async () => {
      if (service?.id) {
        const body = updateBody(draft, service, currency, digits);
        return body ? updateService(service.id, body) : service;
      }
      const body = createBody(draft, digits);
      attempt.current = attemptFor(attempt.current, body, randomUUID);
      return createService(body, attempt.current.key);
    },
    onSuccess: () => {
      attempt.current = null;
      void client.invalidateQueries({ queryKey: ownServicesKey });
      onClose();
    },
  });
  const refusal = priceProblemOf(save.error);
  useAnnounce(refusal ? t(refusal.code === 'tutoring.fx_rate_missing' ? 'mobile.tutorServices.form.fxMissing' : 'mobile.tutorServices.form.floorRefused') : undefined);

  const set = (patch: Partial<ServiceDraft>) => {
    setDraft((current) => ({ ...current, ...patch }));
    save.reset();
  };
  const setPrice = (duration: number, amount: string) => set({ prices: draft.prices.map((row) => (row.duration === duration ? { ...row, amount } : row)) });

  function submit() {
    setTried(true);
    if (!isValid(problems)) return;
    save.mutate();
  }

  const showProblem = (key: keyof typeof SERVICE_PROBLEM_LABEL) => (tried && problems.form.includes(key) ? t(SERVICE_PROBLEM_LABEL[key]) : undefined);
  const title = service ? t('mobile.tutorServices.form.editTitle') : t(mode === 'ONLINE' ? 'mobile.tutorServices.form.newOnline' : 'mobile.tutorServices.form.newHome');

  return (
    <Sheet visible avoidKeyboard title={title} onClose={onClose}>
      {mode === 'ONLINE' ? (
        <View style={{ gap: spacing[2] }}>
          <Text variant="label">{t('mobile.tutorServices.form.classroom')}</Text>
          {service ? (
            <Text>{t(MEDIA_LABEL[draft.mediaFormat])}</Text>
          ) : (
            <ChipSelect
              accessibilityLabel={t('mobile.tutorServices.form.classroom')}
              options={(['VIDEO', 'AUDIO'] as const).map((format) => ({ value: format, label: t(MEDIA_LABEL[format]) }))}
              selected={[draft.mediaFormat]}
              onChange={([format]) => format && set({ mediaFormat: format })}
            />
          )}
        </View>
      ) : null}

      <TextField
        label={t('mobile.tutorServices.form.description')}
        hint={t('mobile.tutorServices.form.reviewed')}
        error={showProblem('descriptionLong')}
        value={draft.description}
        onChangeText={(description) => set({ description })}
        multiline
        style={{ minHeight: 96, textAlignVertical: 'top' }}
      />

      <View style={{ gap: spacing[2] }}>
        <Text variant="label">{t('mobile.tutorServices.form.subjects')}</Text>
        {subjects.length === 0 ? <Text variant="caption">{t('mobile.tutorServices.form.noSubjects')}</Text> : null}
        <ChipSelect multiple accessibilityLabel={t('mobile.tutorServices.form.subjects')} options={subjects} selected={draft.subjectIds} onChange={(subjectIds) => set({ subjectIds })} />
        {showProblem('subjectsRequired') || showProblem('subjectsMany') ? (
          <Text variant="caption" tone="destructive" accessibilityRole="alert">
            {showProblem('subjectsRequired') ?? showProblem('subjectsMany')}
          </Text>
        ) : null}
      </View>

      <View style={{ gap: spacing[2] }}>
        <Text variant="label">{t('mobile.tutorServices.form.ages')}</Text>
        <ChipSelect multiple accessibilityLabel={t('mobile.tutorServices.form.ages')} options={AGE_GROUPS.map((group) => ({ value: group, label: t(AGE_LABEL[group]) }))} selected={draft.ageGroups} onChange={(ageGroups) => set({ ageGroups })} />
        <Text variant="caption">{t('mobile.tutorServices.form.agesHint')}</Text>
      </View>

      <View style={{ gap: spacing[3] }}>
        <Text variant="label">{t('mobile.tutorServices.form.prices', { currency: currency ?? '' })}</Text>
        {draft.prices.map((row) => {
          const floor = draft.deliveryMode === 'ONLINE' ? floorFor(view.floors, draft.mediaFormat, row.duration) : undefined;
          const refused = refusal?.code === 'tutoring.price_below_floor' && refusal.durationMinutes === row.duration;
          const error = tried && problems.priceInvalid.includes(row.duration)
            ? t('mobile.tutorServices.form.priceInvalid')
            : (tried && problems.belowFloor.includes(row.duration)) || refused
              ? t('mobile.tutorServices.form.belowFloor', { amount: money(refused && refusal.floorMinor !== undefined ? refusal.floorMinor : (floor ?? 0)) })
              : undefined;
          return (
            <TextField
              key={row.duration}
              label={t('mobile.tutorServices.form.priceFor', { minutes: row.duration })}
              hint={floor !== undefined ? t('mobile.tutorServices.form.floor', { amount: money(floor) }) : t('mobile.tutorServices.form.noPriceHint')}
              error={error}
              value={row.amount}
              onChangeText={(amount) => setPrice(row.duration, amount)}
              keyboardType="decimal-pad"
              autoComplete="off"
            />
          );
        })}
        {tried && problems.form.includes('pricesRequired') ? (
          <Text variant="caption" tone="destructive" accessibilityRole="alert">
            {t(SERVICE_PROBLEM_LABEL.pricesRequired)}
          </Text>
        ) : null}
        {view.floorsUnavailable && mode === 'ONLINE' ? <Text variant="caption">{t('mobile.tutorServices.form.floorsUnavailable')}</Text> : null}
      </View>

      {mode === 'HOME' ? (
        <>
          <View style={{ gap: spacing[2] }}>
            <Text variant="label">{t('mobile.tutorServices.form.places')}</Text>
            {places.length === 0 ? <Text variant="caption">{t('mobile.tutorServices.form.noPlaces')}</Text> : null}
            <ChipSelect multiple accessibilityLabel={t('mobile.tutorServices.form.places')} options={places} selected={draft.locationIds} onChange={(locationIds) => set({ locationIds })} />
            {showProblem('placesRequired') || showProblem('placesMany') ? (
              <Text variant="caption" tone="destructive" accessibilityRole="alert">
                {showProblem('placesRequired') ?? showProblem('placesMany')}
              </Text>
            ) : null}
          </View>
          <TextField
            label={t('mobile.tutorServices.form.travel')}
            hint={t('mobile.tutorServices.form.reviewed')}
            error={showProblem('travelLong')}
            value={draft.travelDescription}
            onChangeText={(travelDescription) => set({ travelDescription })}
          />
        </>
      ) : null}

      <TextField
        label={t('mobile.tutorServices.form.notice')}
        hint={t('mobile.tutorServices.form.range', { min: SERVICE_LIMITS.notice.min, max: SERVICE_LIMITS.notice.max })}
        error={showProblem('noticeInvalid')}
        value={draft.minNoticeHours}
        onChangeText={(minNoticeHours) => set({ minNoticeHours })}
        keyboardType="number-pad"
      />
      <TextField
        label={t('mobile.tutorServices.form.horizon')}
        hint={t('mobile.tutorServices.form.range', { min: SERVICE_LIMITS.horizon.min, max: SERVICE_LIMITS.horizon.max })}
        error={showProblem('horizonInvalid')}
        value={draft.bookingHorizonDays}
        onChangeText={(bookingHorizonDays) => set({ bookingHorizonDays })}
        keyboardType="number-pad"
      />
      <TextField
        label={t('mobile.tutorServices.form.buffer')}
        hint={t('mobile.tutorServices.form.range', { min: SERVICE_LIMITS.buffer.min, max: SERVICE_LIMITS.buffer.max })}
        error={showProblem('bufferInvalid')}
        value={draft.bufferMinutes}
        onChangeText={(bufferMinutes) => set({ bufferMinutes })}
        keyboardType="number-pad"
      />

      {refusal ? (
        <Text accessibilityRole="alert" tone="destructive">
          {refusal.code === 'tutoring.fx_rate_missing'
            ? t('mobile.tutorServices.form.fxMissing')
            : refusal.floorMinor !== undefined
              ? t('mobile.tutorServices.form.floorRefusedAmount', { amount: money(refusal.floorMinor) })
              : t('mobile.tutorServices.form.floorRefused')}
        </Text>
      ) : save.isError ? (
        <ProblemBanner error={save.error} fallbackTitle={t('mobile.tutorServices.form.failed')} fallbackBody={t('mobile.tutorDirectory.tryAgain')} />
      ) : null}
      <Button label={t('common.save')} loading={save.isPending} onPress={submit} />
      <Button variant="secondary" label={t('common.cancel')} onPress={onClose} />
    </Sheet>
  );
}
