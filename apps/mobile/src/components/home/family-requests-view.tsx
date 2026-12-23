import { router } from 'expo-router';
import { useState } from 'react';
import { ActivityIndicator, Pressable, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { currentTimes, FILTER_STATUSES, knownStatus } from '@/lib/home/rules';
import { useFamilyRequests } from '@/lib/home/queries';
import type { FamilyRequest, HomeStatus } from '@/lib/home/types';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { useLessonTime } from '../lessons/parts';
import { Failure, NeedsConnection } from '../tutor-directory/states';
import { ChipSelect } from '../tutoring/chips';
import { Button, EmptyState, Text } from '../ui';

import { LessonsSwitch } from './lessons-switch';
import { HomeStatusChip, PaymentNote } from './parts';

/**
 * "My home requests": the tutors the family asked to come to the learner's home, newest first, a page at a time, optionally of one
 * status (the API's own `status` filter: nothing is filtered on the phone). A row has the tutor, the child's first name, the chip and
 * the first time that applies (agreed, else proposed, else asked for) in the person's zone and calendar with the zone named. No price
 * anywhere: payment is arranged directly with the tutor.
 */
export function FamilyRequestsView() {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const [status, setStatus] = useState<HomeStatus | undefined>(undefined);
  return (
    <View style={{ gap: spacing[4] }}>
      <LessonsSwitch active="home" />
      <PaymentNote />
      <ChipSelect
        clearable
        accessibilityLabel={t('mobile.home.list.filter')}
        options={FILTER_STATUSES.map((value) => ({ value, label: t(`mobile.home.status.${value}`) }))}
        selected={status ? [status] : []}
        onChange={([next]) => setStatus(next)}
      />
      <Requests status={status} />
    </View>
  );
}

function Requests({ status }: { status: HomeStatus | undefined }) {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const requests = useFamilyRequests(status);
  const retry = () => void requests.refetch();
  if (requests.isError && !requests.data) return <Failure error={requests.error} fallback={t('mobile.home.list.loadFailed')} onRetry={retry} />;
  if (!requests.data) return requests.fetchStatus === 'paused' ? <NeedsConnection onRetry={retry} /> : <ActivityIndicator color={colors.primary} />;
  const rows = requests.data.pages.flatMap((page) => page.items);
  if (rows.length === 0) {
    return (
      <EmptyState icon={{ ios: 'house', android: 'home' }} title={t('mobile.home.list.title')} body={t(status ? 'mobile.home.list.emptyFiltered' : 'mobile.home.list.empty')}>
        {status ? null : <Button variant="secondary" label={t('mobile.home.list.find')} onPress={() => router.replace('/tutor-directory')} />}
      </EmptyState>
    );
  }
  return (
    <View accessibilityLabel={t('mobile.home.list.title')} style={{ gap: spacing[3] }}>
      {rows.map((request) => (
        <Row key={request.id} request={request} />
      ))}
      {requests.isError ? <Failure error={requests.error} fallback={t('mobile.home.list.loadFailed')} onRetry={() => void requests.fetchNextPage()} /> : null}
      {requests.hasNextPage && !requests.isError ? <Button fullWidth={false} variant="ghost" label={t('mobile.tutorDirectory.more')} loading={requests.isFetchingNextPage} onPress={() => void requests.fetchNextPage()} /> : null}
    </View>
  );
}

function Row({ request }: { request: FamilyRequest }) {
  const t = useTranslations();
  const { colors, radiusRoles, spacing } = useAppTheme();
  const lessonTime = useLessonTime();
  const first = currentTimes(request);
  const time = lessonTime(first.times[0]?.startsAt);
  const tutor = request.tutorName ?? t('mobile.lessons.confirm.tutorFallback');
  const learner = request.learner?.available === false ? '' : (request.learner?.firstName ?? '');
  const firstLine = time.when ? t(`mobile.home.list.first.${first.kind}`, { when: time.when }) : '';
  const status = knownStatus(request.status);
  const open = () => {
    if (request.id) router.push({ pathname: '/tutor-directory/home-requests/[requestId]', params: { requestId: request.id } });
  };
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={[t('mobile.home.list.with', { tutor }), learner ? t('mobile.home.list.for', { name: learner }) : '', firstLine, time.zone, t(`mobile.home.status.${status}`)].filter(Boolean).join(', ')}
      onPress={open}
      style={{ gap: spacing[1], padding: spacing[4], borderRadius: radiusRoles.card, borderWidth: 1, borderColor: colors.border, backgroundColor: colors.card }}>
      <HomeStatusChip status={status} />
      <Text variant="heading">{t('mobile.home.list.with', { tutor })}</Text>
      {learner ? <Text variant="label">{t('mobile.home.list.for', { name: learner })}</Text> : null}
      {firstLine ? <Text>{firstLine}</Text> : null}
      {time.zone ? <Text variant="caption">{time.zone}</Text> : null}
    </Pressable>
  );
}
