import { router } from 'expo-router';
import { useState } from 'react';
import { ActivityIndicator, Pressable, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { placesAreOff } from '@/lib/groups/places';
import { useEnrolments, usePlaces } from '@/lib/groups/queries';
import { enrolmentTone, groupRoomParams, knownEnrolmentStatus, nextSessionOf, sessionJoinState, sessionProgress } from '@/lib/groups/rules';
import type { EnrolmentScope, GroupEnrolment } from '@/lib/groups/types';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { LessonsSwitch } from '../home/lessons-switch';
import { useNow } from '../lessons/use-now';
import { Failure, NeedsConnection } from '../tutor-directory/states';
import { Button, EmptyState, SegmentedControl, Text } from '../ui';

import { Pill, useGroupTimes } from './parts';
import { PlacesRows } from './places-list';

/**
 * "My group classes": the family's upcoming and past enrolments (the API's two scopes, paged). A row is the class, the tutor, the
 * child's first name, the state, the next class in the person's zone and calendar, how many classes were taught, and Join while the next
 * class is open (from the class's own `canJoin`). Shown beside the online lessons and the home requests, and only once the family
 * has something here.
 */
export function EnrolmentsView() {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const [scope, setScope] = useState<EnrolmentScope>('UPCOMING');
  return (
    <View style={{ gap: spacing[4] }}>
      <LessonsSwitch active="groups" />
      <SegmentedControl
        accessibilityLabel={t('mobile.groups.mine.scope')}
        options={[
          { value: 'UPCOMING', label: t('mobile.groups.mine.upcoming') },
          { value: 'PAST', label: t('mobile.groups.mine.past') },
        ]}
        value={scope}
        onChange={setScope}
      />
      <Rows scope={scope} />
    </View>
  );
}

function Rows({ scope }: { scope: EnrolmentScope }) {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const enrolments = useEnrolments(scope);
  // M47d: the family's requests and places in classes at a home are listed under the classes (a refusal while home tutorials are off says nothing).
  const places = usePlaces(scope);
  const placeRows = places.data?.pages.flatMap((page) => page.items) ?? [];
  const placeError = places.isError && !placesAreOff(places.error) ? places.error : null;
  const retry = () => void enrolments.refetch();
  if (enrolments.isError && !enrolments.data) return <Failure error={enrolments.error} fallback={t('mobile.groups.mine.loadFailed')} onRetry={retry} />;
  if (!enrolments.data) return enrolments.fetchStatus === 'paused' ? <NeedsConnection onRetry={retry} /> : <ActivityIndicator color={colors.primary} />;
  const rows = enrolments.data.pages.flatMap((page) => page.items);
  const placesList = (
    <PlacesRows rows={placeRows} error={placeError} hasNextPage={places.hasNextPage} fetching={places.isFetchingNextPage} onMore={() => void places.fetchNextPage()} onRetry={() => void (placeRows.length ? places.fetchNextPage() : places.refetch())} />
  );
  if (rows.length === 0 && (placeRows.length > 0 || placeError)) return <View style={{ gap: spacing[3] }}>{placesList}</View>;
  if (rows.length === 0) {
    return (
      <EmptyState
        icon={{ ios: 'person.3.fill', android: 'groups' }}
        title={t(scope === 'UPCOMING' ? 'mobile.groups.mine.emptyUpcomingTitle' : 'mobile.groups.mine.emptyPastTitle')}
        body={t(scope === 'UPCOMING' ? 'mobile.groups.mine.emptyUpcomingBody' : 'mobile.groups.mine.emptyPastBody')}>
        {scope === 'UPCOMING' ? <Button variant="secondary" label={t('mobile.groups.mine.find')} onPress={() => router.replace('/tutor-directory/group-classes')} /> : null}
      </EmptyState>
    );
  }
  return (
    <View accessibilityLabel={t('mobile.groups.mine.rows')} style={{ gap: spacing[3] }}>
      {rows.map((enrolment) => (
        <Row key={enrolment.id} enrolment={enrolment} />
      ))}
      {enrolments.isError ? <Failure error={enrolments.error} fallback={t('mobile.groups.mine.loadFailed')} onRetry={() => void enrolments.fetchNextPage()} /> : null}
      {enrolments.hasNextPage && !enrolments.isError ? <Button fullWidth={false} variant="ghost" label={t('mobile.tutorDirectory.more')} loading={enrolments.isFetchingNextPage} onPress={() => void enrolments.fetchNextPage()} /> : null}
      {placesList}
    </View>
  );
}

function Row({ enrolment }: { enrolment: GroupEnrolment }) {
  const t = useTranslations();
  const { colors, radiusRoles, spacing } = useAppTheme();
  const times = useGroupTimes();
  const status = knownEnrolmentStatus(enrolment.status);
  const paid = status === 'CONFIRMED';
  const now = useNow(paid, 30_000);
  const next = nextSessionOf(enrolment.sessions, now);
  const progress = sessionProgress(enrolment.sessions);
  const learner = enrolment.learner?.firstName ?? '';
  const tutor = enrolment.tutor?.displayName ?? t('mobile.lessons.confirm.tutorFallback');
  const joinable = !!next && sessionJoinState(next, now) === 'open';
  const open = () => enrolment.id && router.push({ pathname: '/tutor-directory/group-enrolments/[enrolmentId]', params: { enrolmentId: enrolment.id } });
  const statusText = t(status ? `mobile.groups.status.enrolment.${status}` : 'mobile.groups.status.unknown');

  return (
    <View style={{ gap: spacing[2] }}>
      <Pressable
        accessibilityRole="button"
        accessibilityLabel={[enrolment.classTitle, tutor, learner, next?.startsAt ? times.when(next.startsAt) : '', statusText].filter(Boolean).join(', ')}
        onPress={open}
        style={{ gap: spacing[1], padding: spacing[4], borderRadius: radiusRoles.card, borderWidth: 1, borderColor: colors.border, backgroundColor: colors.card }}>
        <Pill label={statusText} tone={enrolmentTone(status)} />
        <Text variant="heading">{enrolment.classTitle ?? ''}</Text>
        <Text>{t('mobile.groups.list.with', { name: tutor })}</Text>
        {learner ? <Text variant="label">{t('mobile.groups.enrolment.for', { name: learner })}</Text> : null}
        {next?.startsAt ? <Text>{t('mobile.groups.mine.next', { when: times.when(next.startsAt) })}</Text> : null}
        {progress.total > 0 && (paid || status === 'COMPLETED') ? <Text variant="caption">{t('mobile.groups.enrolment.progress', { done: progress.done, total: progress.total })}</Text> : null}
      </Pressable>
      {joinable && next?.id ? <Button label={t('mobile.groups.enrolment.join')} onPress={() => router.push({ pathname: '/tutor-classroom/group/[sessionId]', params: groupRoomParams(next.id!, 'family') })} /> : null}
    </View>
  );
}
