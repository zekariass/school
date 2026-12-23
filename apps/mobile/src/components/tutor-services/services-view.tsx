import { useMutation, useQueryClient } from '@tanstack/react-query';
import { router } from 'expo-router';
import { useState } from 'react';
import { ActivityIndicator, Alert, Pressable, Switch, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { currencyDigits, currencyUnits, formatMoney } from '@/lib/fees/money';
import { usePreferences } from '@/lib/preferences/preferences-provider';
import { useCountries } from '@/lib/tutor-directory/queries';
import type { DeliveryChoice } from '@/lib/tutor-directory/types';
import { ownServicesKey } from '@/lib/tutoring/keys';
import { pricesByLength, serviceKind } from '@/lib/tutoring/lessons';
import { useOwnPreview, useOwnProfile, useOwnServices } from '@/lib/tutoring/queries';
import { deleteService, pauseService, resumeService } from '@/lib/tutoring/requests';
import { SERVICE_SWITCHES, serviceOf, switchAvailable, type SwitchKey } from '@/lib/tutoring/service-form';
import type { ServiceView, ServicesView } from '@/lib/tutoring/types';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { ProblemBanner } from '../problem-banner';
import { Failure, NeedsConnection } from '../tutor-directory/states';
import { KindLine } from '../tutoring/service-kind';
import { Button, Card, DividedFrame, Notice, Text } from '../ui';

import { ServiceSheet } from './service-sheet';

interface Editing {
  mode: DeliveryChoice;
  service: ServiceView | null;
}

const SWITCH_LABEL = {
  INDIVIDUAL_ONLINE: 'mobile.tutorServices.switch.INDIVIDUAL_ONLINE',
  INDIVIDUAL_HOME: 'mobile.tutorServices.switch.INDIVIDUAL_HOME',
  GROUP_ONLINE: 'mobile.tutorServices.switch.GROUP_ONLINE',
  GROUP_HOME: 'mobile.tutorServices.switch.GROUP_HOME',
} as const satisfies Record<SwitchKey, string>;

/**
 * The tutor's services: the four switches (the group ones are off until group classes arrive), each individual service with its
 * prices and rules, and the way to Time off. Free listing is told where the listing subscription would be. Every rule is the API's:
 * a refusal is shown in its own words.
 */
export function ServicesList() {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const services = useOwnServices();
  const profile = useOwnProfile();
  const preview = useOwnPreview();
  const countries = useCountries();
  const [editing, setEditing] = useState<Editing | null>(null);
  const retry = () => void services.refetch();

  if (services.isError) return <Failure error={services.error} fallback={t('mobile.tutorServices.loadFailed')} onRetry={retry} />;
  if (!services.data) return services.fetchStatus === 'paused' ? <NeedsConnection onRetry={retry} /> : <ActivityIndicator color={colors.primary} />;

  const view = services.data;
  const digits = view.currencyCode ? currencyDigits(view.currencyCode, currencyUnits(countries.data)) : 2;
  const placeCount = (profile.data?.locations ?? []).length;

  return (
    <View style={{ gap: spacing[4] }}>
      {preview.data?.listingMode === 'FREE' ? (
        <Notice tone="info" title={t('mobile.tutorServices.listingFree.title')}>
          {t('mobile.tutorServices.listingFree.body')}
        </Notice>
      ) : null}

      <Text tone="muted">{t('mobile.tutorServices.intro')}</Text>
      <DividedFrame>
        {SERVICE_SWITCHES.map((entry) => (
          <SwitchRow
            key={entry.key}
            switchKey={entry.key}
            view={view}
            placeCount={placeCount}
            onTurnOn={() => setEditing({ mode: entry.mode, service: null })}
          />
        ))}
      </DividedFrame>

      {(view.services ?? []).map((service) => (
        <ServiceCard key={service.id} service={service} digits={digits} onEdit={() => setEditing({ mode: service.deliveryMode ?? 'ONLINE', service })} />
      ))}

      <Button variant="secondary" label={t('mobile.tutorServices.timeOff.open')} onPress={() => router.push('/tutor-services/time-off')} />
      {editing ? <ServiceSheet key={editing.service?.id ?? editing.mode} service={editing.service} mode={editing.mode} view={view} profile={profile.data} digits={digits} onClose={() => setEditing(null)} /> : null}
    </View>
  );
}

function SwitchRow({ switchKey, view, placeCount, onTurnOn }: { switchKey: SwitchKey; view: ServicesView; placeCount: number; onTurnOn: () => void }) {
  const t = useTranslations();
  const { colors, spacing, minTouchTarget } = useAppTheme();
  const client = useQueryClient();
  const entry = SERVICE_SWITCHES.find((candidate) => candidate.key === switchKey)!;
  const existing = entry.teaching === 'INDIVIDUAL' ? serviceOf(view, entry.mode) : undefined;
  const available = switchAvailable(switchKey, view, placeCount);
  const remove = useMutation({ gcTime: 0, mutationFn: (id: string) => deleteService(id), onSuccess: () => void client.invalidateQueries({ queryKey: ownServicesKey }) });
  const on = existing !== undefined;
  const disabled = !on && !available;
  const reason =
    entry.teaching === 'GROUP' ? t('mobile.tutorServices.groupSoon') : switchKey === 'INDIVIDUAL_HOME' && !on && !available ? t(view.homeEnabled === true ? 'mobile.tutorServices.homeNeedsPlace' : 'mobile.tutorServices.homeOff') : null;

  function change(next: boolean) {
    if (next) onTurnOn();
    else if (existing?.id) {
      Alert.alert(t('mobile.tutorServices.deleteTitle'), t('mobile.tutorServices.deleteBody'), [
        { text: t('common.cancel'), style: 'cancel' },
        { text: t('common.delete'), style: 'destructive', onPress: () => remove.mutate(existing.id!) },
      ]);
    }
  }

  return (
    <View style={{ gap: spacing[1], paddingHorizontal: spacing[4], paddingVertical: spacing[2] }}>
      <Pressable
        accessibilityRole="switch"
        accessibilityLabel={t(SWITCH_LABEL[switchKey])}
        accessibilityState={{ checked: on, disabled }}
        disabled={disabled}
        onPress={() => change(!on)}
        style={{ flexDirection: 'row', alignItems: 'center', gap: spacing[3], minHeight: minTouchTarget, opacity: disabled ? 0.55 : 1 }}>
        <Text style={{ flex: 1 }}>{t(SWITCH_LABEL[switchKey])}</Text>
        <View pointerEvents="none" accessibilityElementsHidden importantForAccessibility="no-hide-descendants">
          <Switch accessibilityLabel={t(SWITCH_LABEL[switchKey])} value={on} disabled={disabled} trackColor={{ true: colors.primary, false: colors.border }} />
        </View>
      </Pressable>
      {reason ? <Text variant="caption">{reason}</Text> : null}
      {remove.isError ? <ProblemBanner error={remove.error} fallbackTitle={t('mobile.tutorServices.actionFailed')} fallbackBody={t('mobile.tutorDirectory.tryAgain')} /> : null}
    </View>
  );
}

function ServiceCard({ service, digits, onEdit }: { service: ServiceView; digits: number; onEdit: () => void }) {
  const t = useTranslations();
  const { locale } = usePreferences();
  const { colors, spacing } = useAppTheme();
  const client = useQueryClient();
  const toggle = useMutation({
    gcTime: 0,
    mutationFn: () => (service.status === 'PAUSED' ? resumeService(service.id!) : pauseService(service.id!)),
    onSuccess: () => void client.invalidateQueries({ queryKey: ownServicesKey }),
  });
  const paused = service.status === 'PAUSED';
  const remove = useMutation({ gcTime: 0, mutationFn: () => deleteService(service.id!), onSuccess: () => void client.invalidateQueries({ queryKey: ownServicesKey }) });
  const subjects = (service.subjects ?? []).map((subject) => subject.name).filter(Boolean);
  const failure = toggle.error ?? remove.error;

  function confirmDelete() {
    Alert.alert(t('mobile.tutorServices.deleteTitle'), t('mobile.tutorServices.deleteBody'), [
      { text: t('common.cancel'), style: 'cancel' },
      { text: t('common.delete'), style: 'destructive', onPress: () => remove.mutate() },
    ]);
  }

  return (
    <Card>
      <View style={{ flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between', gap: spacing[2] }}>
        <KindLine kind={serviceKind(service)} />
        <Text variant="label" style={{ color: paused ? colors.mutedForeground : colors.success }}>
          {t(paused ? 'mobile.tutorServices.status.PAUSED' : 'mobile.tutorServices.status.ACTIVE')}
        </Text>
      </View>
      {subjects.length > 0 ? <Text variant="label">{subjects.join(' · ')}</Text> : null}
      {service.description ? <Text>{service.description}</Text> : null}
      {pricesByLength(service.prices).map((price) =>
        price.priceMinor !== undefined && price.currencyCode ? (
          <Text key={price.durationMinutes}>{t('mobile.tutoring.profile.priceLine', { minutes: price.durationMinutes ?? 0, amount: formatMoney(price.priceMinor, price.currencyCode, locale, { [price.currencyCode]: digits }) })}</Text>
        ) : null,
      )}
      <Text variant="caption">
        {[
          t('mobile.tutorServices.rules.notice', { hours: service.minNoticeHours ?? 0 }),
          t('mobile.tutorServices.rules.horizon', { days: service.bookingHorizonDays ?? 0 }),
          t('mobile.tutorServices.rules.buffer', { minutes: service.bufferMinutes ?? 0 }),
        ].join(' · ')}
      </Text>
      {failure ? <ProblemBanner error={failure} fallbackTitle={t('mobile.tutorServices.actionFailed')} fallbackBody={t('mobile.tutorDirectory.tryAgain')} /> : null}
      <View style={{ flexDirection: 'row', gap: spacing[3] }}>
        <View style={{ flex: 1 }}>
          <Button variant="secondary" size="medium" label={t('common.edit')} onPress={onEdit} />
        </View>
        <View style={{ flex: 1 }}>
          <Button variant="secondary" size="medium" label={t(paused ? 'mobile.tutorServices.resume' : 'mobile.tutorServices.pause')} loading={toggle.isPending} onPress={() => toggle.mutate()} />
        </View>
      </View>
      <Button variant="destructive" label={t('common.delete')} loading={remove.isPending} onPress={confirmDelete} />
    </Card>
  );
}
