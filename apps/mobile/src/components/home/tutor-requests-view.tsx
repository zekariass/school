import { router } from 'expo-router';
import { useState } from 'react';
import { ActivityIndicator, Pressable, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { currentTimes, FILTER_STATUSES, knownStatus } from '@/lib/home/rules';
import { useTutorRequests } from '@/lib/home/queries';
import type { HomeStatus, TutorRequest } from '@/lib/home/types';
import { usePreferences } from '@/lib/preferences/preferences-provider';
import { localName } from '@/lib/tutor-directory/model';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { useLessonTime } from '../lessons/parts';
import { Failure, NeedsConnection } from '../tutor-directory/states';
import { ChipSelect } from '../tutoring/chips';
import { Button, EmptyState, Text } from '../ui';

import { HomeStatusChip, PaymentNote, useAgeBandText } from './parts';

/**
 * The tutor's home requests: families asking to come to a learner's home, newest first, a page at a time, optionally of one status
 * (the API's own filter). A row shows the learner as the API gives it to a tutor (first name, age band, grade; **never who the
 * family is**), the chip and the first time that applies in the tutor's zone. A request that ended shows no learner and no words.
 */
export function TutorRequestsView() {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const [status, setStatus] = useState<HomeStatus | undefined>(undefined);
  return (
    <View style={{ gap: spacing[4] }}>
      <Text>{t('mobile.home.tutorList.hint')}</Text>
      <PaymentNote />
      <ChipSelect
        clearable
        accessibilityLabel={t('mobile.home.tutorList.filter')}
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
  const requests = useTutorRequests(status);
  const retry = () => void requests.refetch();
  if (requests.isError && !requests.data) return <Failure error={requests.error} fallback={t('mobile.home.tutorList.loadFailed')} onRetry={retry} />;
  if (!requests.data) return requests.fetchStatus === 'paused' ? <NeedsConnection onRetry={retry} /> : <ActivityIndicator color={colors.primary} />;
  const rows = requests.data.pages.flatMap((page) => page.items);
  if (rows.length === 0) {
    return <EmptyState icon={{ ios: 'house', android: 'home' }} title={t('mobile.home.tutorList.title')} body={t(status ? 'mobile.home.tutorList.emptyFiltered' : 'mobile.home.tutorList.empty')} />;
  }
  return (
    <View accessibilityLabel={t('mobile.home.tutorList.title')} style={{ gap: spacing[3] }}>
      {rows.map((request) => (
        <Row key={request.id} request={request} />
      ))}
      {requests.isError ? <Failure error={requests.error} fallback={t('mobile.home.tutorList.loadFailed')} onRetry={() => void requests.fetchNextPage()} /> : null}
      {requests.hasNextPage && !requests.isError ? <Button fullWidth={false} variant="ghost" label={t('mobile.tutorDirectory.more')} loading={requests.isFetchingNextPage} onPress={() => void requests.fetchNextPage()} /> : null}
    </View>
  );
}

function Row({ request }: { request: TutorRequest }) {
  const t = useTranslations();
  const { locale } = usePreferences();
  const { colors, radiusRoles, spacing } = useAppTheme();
  const lessonTime = useLessonTime();
  const ageText = useAgeBandText();
  const first = currentTimes(request);
  const time = lessonTime(first.times[0]?.startsAt);
  const learner = request.learner;
  const grade = localName(learner?.grade, locale) || learner?.gradeLabel || '';
  const detail = [learner?.ageBand ? ageText(learner.ageBand) : '', grade ? t('mobile.tutoring.children.grade', { grade }) : ''].filter(Boolean).join(' · ');
  const firstLine = time.when ? t(`mobile.home.list.firstTutor.${first.kind}`, { when: time.when }) : '';
  const status = knownStatus(request.status);
  const title = learner?.firstName ?? t('mobile.home.tutorList.withheld');
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={[title, detail, firstLine, time.zone, t(`mobile.home.status.${status}`)].filter(Boolean).join(', ')}
      onPress={() => {
        if (request.id) router.push({ pathname: '/tutor-services/home-requests/[requestId]', params: { requestId: request.id } });
      }}
      style={{ gap: spacing[1], padding: spacing[4], borderRadius: radiusRoles.card, borderWidth: 1, borderColor: colors.border, backgroundColor: colors.card }}>
      <HomeStatusChip status={status} />
      <Text variant="heading">{title}</Text>
      {detail ? <Text variant="caption">{detail}</Text> : null}
      {firstLine ? <Text>{firstLine}</Text> : null}
      {time.zone ? <Text variant="caption">{time.zone}</Text> : null}
    </Pressable>
  );
}
