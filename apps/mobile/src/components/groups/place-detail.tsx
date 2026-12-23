import { useQueryClient } from '@tanstack/react-query';
import { router } from 'expo-router';
import { useState } from 'react';
import { ActivityIndicator, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { gk } from '@/lib/groups/keys';
import { cancelKind, familyReasons, knownClosedBy, knownPlaceStatus, placeActions } from '@/lib/groups/places';
import { usePlace } from '@/lib/groups/queries';
import { cancelPlace } from '@/lib/groups/requests';
import { isGone } from '@/lib/groups/rules';
import type { GroupPlace } from '@/lib/groups/types';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Failure, NeedsConnection, NothingHere } from '../tutor-directory/states';
import { Button, Card, Text } from '../ui';

import { AreaLine, HomeNote, HomePriceLine, PlaceChip, usePlaceReasonText } from './home-parts';
import { PlaceReasonSheet } from './place-reason-sheet';
import { useGroupTimes } from './parts';
import { VenueReveal } from './venue-reveal';

/**
 * One request or place of the family in a class at a home: its state, the tutor's answer-by time while it waits, the classes, and who
 * ended it and why. Every control follows the place's own `capabilities` and `status` (withdraw or end; **Show the place** only for an
 * accepted place whose venue the API lets this adult read), never a role. The venue is not in this answer: it is read on demand by
 * `VenueReveal`. Nothing was paid, so nothing is refunded and no amount but the informative price is shown. A 404 is "nothing here".
 */
export function PlaceDetail({ placeId }: { placeId: string }) {
  const t = useTranslations();
  const { colors } = useAppTheme();
  const place = usePlace(placeId);
  const retry = () => void place.refetch();
  if (place.isError && isGone(place.error)) return <NothingHere />;
  if (place.isError && !place.data) return <Failure error={place.error} fallback={t('mobile.groups.home.place.loadFailed')} onRetry={retry} />;
  if (!place.data) return place.fetchStatus === 'paused' ? <NeedsConnection onRetry={retry} /> : <ActivityIndicator color={colors.primary} />;
  return <Body place={place.data} />;
}

function Body({ place }: { place: GroupPlace }) {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const client = useQueryClient();
  const times = useGroupTimes();
  const reasonText = usePlaceReasonText();
  const [ending, setEnding] = useState(false);
  const status = knownPlaceStatus(place.status);
  const actions = placeActions({ status, capabilities: place.capabilities });
  const sessions = place.sessions ?? [];
  const first = sessions[0];
  const learner = place.learner?.firstName ?? '';
  const tutor = place.tutor?.displayName ?? t('mobile.lessons.confirm.tutorFallback');
  const closedBy = knownClosedBy(place.closure?.byRole);
  const ended = status === 'DECLINED' || status === 'CANCELLED';
  const kind = cancelKind(status);
  const placeId = place.id;

  return (
    <View style={{ gap: spacing[4] }}>
      <Card>
        <PlaceChip status={status} />
        <Text variant="heading">{place.classTitle ?? ''}</Text>
        <Text>{t('mobile.groups.list.with', { name: tutor })}</Text>
        {learner ? <Text variant="label">{t('mobile.groups.enrolment.for', { name: learner })}</Text> : null}
        <AreaLine area={place.area} />
        <HomePriceLine priceMinor={place.pricePerSessionMinor} currency={place.currencyCode} />
        {first?.startsAt ? <Text>{`${times.weekday({ firstSessionAt: first.startsAt })}, ${times.clock(first.startsAt)}`}</Text> : null}
        {first?.startsAt ? <Text variant="caption">{times.yourZone(first.startsAt)}</Text> : null}
        {place.timeZone && first?.startsAt ? <Text variant="caption">{times.classZone({ firstSessionAt: first.startsAt, timeZone: place.timeZone })}</Text> : null}
        {status === 'REQUESTED' ? <Text>{t('mobile.groups.home.place.waiting')}</Text> : null}
        {status === 'REQUESTED' && place.answerBy ? <Text variant="caption">{t('mobile.groups.home.place.answerBy', { when: times.when(place.answerBy) })}</Text> : null}
        {status === 'ACCEPTED' ? <Text>{t('mobile.groups.home.place.accepted')}</Text> : null}
      </Card>

      {ended ? (
        <Card>
          <Text variant="heading">{t('mobile.groups.home.place.closureTitle')}</Text>
          <Text>{closedBy ? t(`mobile.groups.home.place.closedBy.${closedBy}`) : t('mobile.groups.home.place.closedByUnknown')}</Text>
          {place.closure?.reasonCode ? <Text variant="caption">{reasonText(place.closure.reasonCode)}</Text> : null}
          <Text variant="caption">{t('mobile.groups.home.place.nothingPaid')}</Text>
        </Card>
      ) : null}

      {actions.venue && placeId ? <VenueReveal key={placeId} target={{ kind: 'family', placeId }} /> : null}

      {sessions.length > 0 ? (
        <View style={{ gap: spacing[2] }}>
          <Text variant="heading">{t('mobile.groups.home.place.sessions')}</Text>
          {sessions.map((session) => (
            <Card key={session.id ?? session.seq}>
              <Text variant="label">{t('mobile.groups.enrolment.sessionNumber', { number: session.seq ?? 0 })}</Text>
              <Text>{times.when(session.startsAt)}</Text>
              {session.status ? <Text variant="caption">{t(`mobile.groups.status.session.${session.status}`)}</Text> : null}
            </Card>
          ))}
        </View>
      ) : null}

      <HomeNote />

      {place.classId ? <Button variant="secondary" label={t('mobile.groups.home.place.viewClass')} onPress={() => router.push({ pathname: '/tutor-directory/group-class/[classId]', params: { classId: place.classId! } })} /> : null}
      {actions.cancel && placeId ? <Button variant="destructive" label={t(kind === 'withdraw' ? 'mobile.groups.home.place.withdraw' : 'mobile.groups.home.place.cancel')} onPress={() => setEnding(true)} /> : null}
      {ending && placeId ? (
        <PlaceReasonSheet
          title={t(kind === 'withdraw' ? 'mobile.groups.home.cancel.withdrawTitle' : 'mobile.groups.home.cancel.title')}
          body={t('mobile.groups.home.cancel.body')}
          confirmLabel={t(kind === 'withdraw' ? 'mobile.groups.home.cancel.withdrawConfirm' : 'mobile.groups.home.cancel.confirm')}
          codes={familyReasons()}
          reasonText={reasonText}
          run={(code) => cancelPlace(placeId, code)}
          onDone={() => {
            void client.invalidateQueries({ queryKey: gk.place(placeId) });
            void client.invalidateQueries({ queryKey: gk.placesRoot });
          }}
          onClose={() => setEnding(false)}
        />
      ) : null}
    </View>
  );
}
