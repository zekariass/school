import { router } from 'expo-router';
import { useState } from 'react';
import { ActivityIndicator, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { useTranslations } from 'use-intl';

import { useGroupClass } from '@/lib/groups/queries';
import { isHomeClass } from '@/lib/groups/places';
import { CARD_TIMES, enrolParams, isFullTime, isGone, shownPrice, soonestFirst, splitTimes, totalOf } from '@/lib/groups/rules';
import type { GroupClass, WeeklyTime } from '@/lib/groups/types';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { useMoney } from '../fees/fee-ui';
import { Failure, NeedsConnection, NothingHere } from '../tutor-directory/states';
import { MessageTutorButton } from '../tutoring/message-tutor-button';
import { Button, Card, Sheet, Text } from '../ui';

import { AreaLine, HomeNote, HomePriceLine } from './home-parts';
import { ClassImage, TutorLine, useAgesText, useGroupTimes } from './parts';
import { SCREEN_INSET } from '@/lib/theme/layout';

/**
 * One group class: the approved picture, the title and the price of a class, the description (plain text), the tutor with "Message
 * tutor", "About this class", what to expect (the room is host-centred, nothing is recorded) and the room rules; a bar fixed at the
 * bottom opens **Select a weekly time**. A 404 is "nothing here". Everything shown is what the API sent.
 */
export function ClassDetailView({ classId }: { classId: string }) {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const query = useGroupClass(classId);
  const retry = () => void query.refetch();

  const body = (() => {
    if (query.isError && isGone(query.error)) return <NothingHere />;
    if (query.data) return <Body group={query.data} />;
    if (query.isError) return <Failure error={query.error} fallback={t('mobile.groups.class.loadFailed')} onRetry={retry} />;
    return query.fetchStatus === 'paused' ? <NeedsConnection onRetry={retry} /> : <ActivityIndicator color={colors.primary} />;
  })();
  return <View style={{ gap: spacing[4] }}>{body}</View>;
}

/** The fixed bottom bar; drawn by the route beside the scroll so it stays in view. */
export function ClassBar({ classId }: { classId: string }) {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const insets = useSafeAreaInsets();
  const money = useMoney();
  const query = useGroupClass(classId);
  const [open, setOpen] = useState(false);
  if (!query.data) return null;
  const priceMinor = shownPrice(query.data.weeklyTimes, query.data.pricePerSessionMinor);
  const home = isHomeClass(query.data.deliveryMode);
  const price = !home && priceMinor !== undefined && query.data.currencyCode ? t('mobile.groups.card.perClass', { amount: money(priceMinor, query.data.currencyCode) }) : null;
  return (
    <View
      style={{
        flexDirection: 'row',
        alignItems: 'center',
        gap: spacing[3],
        paddingHorizontal: SCREEN_INSET,
        paddingTop: spacing[3],
        paddingBottom: Math.max(insets.bottom, spacing[3]),
        backgroundColor: colors.card,
        borderTopWidth: 1,
        borderTopColor: colors.border,
      }}>
      {price ? (
        <Text variant="label" style={{ flex: 1 }}>
          {price}
        </Text>
      ) : (
        <View style={{ flex: 1 }} />
      )}
      <View style={{ flex: price ? 1.2 : 2 }}>
        <Button label={t('mobile.groups.times.open')} accessibilityState={{ expanded: open }} onPress={() => setOpen(true)} />
      </View>
      {open ? <TimesSheet group={query.data} home={home} onClose={() => setOpen(false)} /> : null}
    </View>
  );
}

function Body({ group }: { group: GroupClass }) {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const money = useMoney();
  const agesText = useAgesText();
  const title = group.title ?? '';
  const priceMinor = shownPrice(group.weeklyTimes, group.pricePerSessionMinor);
  const tutorId = group.tutor?.id;
  const home = isHomeClass(group.deliveryMode);

  return (
    <>
      <ClassImage mediaId={group.imageMediaId} title={title} height={200} large />
      <View style={{ gap: spacing[1] }}>
        <Text variant="title" accessibilityRole="header">
          {title}
        </Text>
        {home ? (
          <>
            <AreaLine area={group.area} />
            <HomePriceLine priceMinor={priceMinor} currency={group.currencyCode} />
          </>
        ) : priceMinor !== undefined && group.currencyCode ? (
          <Text variant="label">{t('mobile.groups.card.perClass', { amount: money(priceMinor, group.currencyCode) })}</Text>
        ) : null}
        {group.subjectName ? <Text variant="caption">{group.subjectName}</Text> : null}
      </View>
      {group.description ? <Text>{group.description}</Text> : null}
      {home ? <HomeNote /> : null}

      <Card>
        <Text variant="heading">{t('mobile.groups.class.tutor')}</Text>
        <TutorLine tutor={group.tutor} />
        {tutorId ? <Button variant="secondary" label={t('mobile.groups.class.viewTutor')} onPress={() => router.push({ pathname: '/tutor-directory/[tutorId]', params: { tutorId } })} /> : null}
        <MessageTutorButton tutorId={tutorId} accepting={undefined} />
      </Card>

      <Card>
        <Text variant="heading">{t('mobile.groups.class.about')}</Text>
        {group.sessionMinutes ? <Text>{t('mobile.groups.class.weekly', { minutes: group.sessionMinutes })}</Text> : null}
        <Text variant="caption">{t('mobile.groups.class.weeklyHint')}</Text>
        <Text>{agesText(group.ageGroups)}</Text>
        <Text variant="caption">{t('mobile.groups.class.forWhom')}</Text>
        {group.maxLearners ? <Text>{t('mobile.groups.class.upTo', { count: group.maxLearners })}</Text> : null}
        <Text variant="caption">{t(home ? 'mobile.groups.home.class.sessionsInfo' : 'mobile.groups.class.sessionsInfo')}</Text>
      </Card>

      {home ? (
        <Card>
          <Text variant="heading">{t('mobile.groups.home.class.howTitle')}</Text>
          <Text>{t('mobile.groups.home.class.how')}</Text>
          <Text>{t('mobile.groups.home.class.venue')}</Text>
        </Card>
      ) : (
        <Card>
          <Text variant="heading">{t('mobile.groups.class.rules')}</Text>
          <Text>{t('mobile.groups.class.hostOnly')}</Text>
          <Text>{t('mobile.groups.class.notRecorded')}</Text>
          <Text>{t('mobile.groups.class.rulesOff')}</Text>
        </Card>
      )}
    </>
  );
}

/**
 * **Select a weekly time**: each time with its weekday and clock in the person's zone, the date of the next (first) class in the
 * person's calendar, the places left (or Full), the total the API sent and the price of a class, and Enrol (the confirm screen's route
 * holds the class id and the time's id). The zone is named, and the class's own only where its clock differs. Three times are shown,
 * the rest after "See more time options".
 */
function TimesSheet({ group, home, onClose }: { group: GroupClass; home: boolean; onClose: () => void }) {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const times = useGroupTimes();
  const [all, setAll] = useState(false);
  const sorted = soonestFirst(group.weeklyTimes);
  const { shown, hidden } = splitTimes(sorted, CARD_TIMES, all);

  return (
    <Sheet visible title={t('mobile.groups.times.title')} onClose={onClose}>
      {sorted.length === 0 ? <Text tone="muted">{t('mobile.groups.times.none')}</Text> : <Text variant="caption">{times.yourZone(sorted[0]?.firstSessionAt)}</Text>}
      <View style={{ gap: spacing[3] }}>
        {shown.map((time) => (
          <TimeBlock
            key={time.id}
            time={time}
            home={home}
            onEnrol={() => {
              onClose();
              if (group.id && time.id) router.push({ pathname: '/tutor-directory/group-class/[classId]/enrol', params: enrolParams(group.id, time.id) });
            }}
          />
        ))}
      </View>
      {hidden > 0 ? <Button fullWidth={false} variant="ghost" label={t('mobile.groups.times.more', { count: hidden })} onPress={() => setAll(true)} /> : null}
    </Sheet>
  );
}

function TimeBlock({ time, home, onEnrol }: { time: WeeklyTime; home: boolean; onEnrol: () => void }) {
  const t = useTranslations();
  const { colors, radiusRoles, spacing } = useAppTheme();
  const money = useMoney();
  const times = useGroupTimes();
  const full = isFullTime(time);
  const total = totalOf(time);
  const currency = time.currencyCode;
  const zoneNote = times.classZone(time);
  return (
    <View style={{ gap: spacing[1], padding: spacing[4], borderRadius: radiusRoles.card, borderWidth: 1, borderColor: colors.border, backgroundColor: colors.card }}>
      <Text variant="heading">{times.short(time)}</Text>
      <Text variant="caption">{times.weekday(time)}</Text>
      {time.firstSessionAt ? <Text>{t('mobile.groups.times.nextClass', { date: times.when(time.firstSessionAt) })}</Text> : null}
      <Text variant="label" tone={full ? 'destructive' : 'default'}>
        {full ? t('mobile.groups.times.full') : t('mobile.groups.times.placesLeft', { count: time.seatsLeft ?? 0 })}
      </Text>
      {!home && total !== undefined && currency ? <Text variant="label">{t('mobile.groups.times.total', { amount: money(total, currency), count: time.sessionCount ?? 0 })}</Text> : null}
      {!home && time.pricePerSessionMinor !== undefined && currency ? <Text variant="caption">{t('mobile.groups.card.perClass', { amount: money(time.pricePerSessionMinor, currency) })}</Text> : null}
      {zoneNote ? <Text variant="caption">{zoneNote}</Text> : null}
      {home ? (
        <Button label={t('mobile.groups.home.times.request')} accessibilityLabel={t('mobile.groups.home.times.requestTime', { time: times.short(time) })} disabled={full} onPress={onEnrol} />
      ) : (
        <Button label={t('mobile.groups.times.enrol')} accessibilityLabel={t('mobile.groups.times.enrolTime', { time: times.short(time) })} disabled={full} onPress={onEnrol} />
      )}
    </View>
  );
}
