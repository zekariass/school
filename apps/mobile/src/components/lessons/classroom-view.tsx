import { useMutation } from '@tanstack/react-query';
import { router } from 'expo-router';
import { useCallback, useMemo, useReducer, useState, type ComponentType, type ReactNode } from 'react';
import { ActivityIndicator, ScrollView, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { useAnnounce } from '@/lib/a11y/use-announce';
import { joinGroupSession } from '@/lib/groups/requests';
import { isHostOnlySeat } from '@/lib/groups/room';
import { classroomReducer, knownSeatRole, roomControls, seatMediaFormat, type SeatRole } from '@/lib/lessons/classroom';
import { useBooking, useLesson } from '@/lib/lessons/queries';
import { joinBooking } from '@/lib/lessons/requests';
import { isRealtimeKitProvider, isSimulatedProvider, joinProblemOf, type JoinProblem } from '@/lib/lessons/rules';
import type { JoinTicket } from '@/lib/lessons/types';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { ProblemBanner } from '../problem-banner';
import { Button, Card, Notice, Text } from '../ui';

import { ReportLesson } from './report-lesson';
import { loadRealtimeRoom, type RealtimeRoomProps } from './room/load-room';
import { SimulatedRoom } from './room/simulated-room';

/** Which seat the screen asks for: the family's own seat, an observer ("Watch"), or the tutor's (host) seat. */
export type Seat = 'family' | 'watch' | 'tutor';

/** What the screen holds of a seat besides the token: the provider and the seat's role. */
interface Held {
  provider: string | undefined;
  role: SeatRole;
  /** The room's kind as the join answer states it (M46b): an audio lesson draws no camera and no video. */
  mediaFormat: 'VIDEO' | 'AUDIO' | undefined;
  /** The host's opaque seat reference (a group room only): the one participant a learner's or observer's seat keeps. */
  hostRef: string | undefined;
}

/**
 * The online classroom of one lesson. First it explains what is asked (nothing is recorded; the camera and the microphone start off
 * and the system asks only when one is turned on; there is no chat) and waits for Join, which asks the API for a seat. The answer's
 * token is a credential: it is copied out of the mutation (`gcTime: 0`, reset at once) into this component's state, handed once to
 * the provider's kit and dropped by the first way out. The kit (`room/realtime-room.tsx`) is loaded lazily and only here: a phone whose
 * installed app has no kit shows "update the app". A SIMULATED provider shows a placeholder room. Leaving always ends the seat.
 *
 * `group` makes it a **group class's room** (M47): `bookingId` is then the session's id, the seat is asked from `POST
 * /tutoring/group-sessions/{id}/join`, the room is host-centred (D64: a learner's or an observer's seat, by the role the API gave it,
 * draws only the host) and the way out leads to the group classes.
 */
export function ClassroomView({ bookingId, seat, group = false }: { bookingId: string; seat: Seat; group?: boolean }) {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const [phase, dispatch] = useReducer(classroomReducer, 'intro');
  const [held, setHeld] = useState<Held | null>(null);
  // The provider's token: this state is its only home, and it is dropped as soon as the kit has taken it or the seat is gone.
  const [token, setToken] = useState<string | null>(null);
  const [Room, setRoom] = useState<ComponentType<RealtimeRoomProps> | null>(null);
  const host = seat === 'tutor';
  // A group room has no booking to read: the join answer states the room's kind.
  const family = useBooking(bookingId, !host && !group);
  const lesson = useLesson(bookingId, host && !group);
  const mediaFormat = host ? lesson.data?.mediaFormat : family.data?.mediaFormat;

  const join = useMutation({
    gcTime: 0,
    // A join answer is a credential: offline it fails at once, and a seat is never asked for later on its own.
    networkMode: 'always',
    mutationFn: () => (group ? joinGroupSession(bookingId, seat === 'watch') : joinBooking(bookingId, seat === 'watch')),
    onSuccess: (ticket: JoinTicket) => {
      // The token leaves the mutation's own copy at once; this state is its only home.
      const kit = isRealtimeKitProvider(ticket.provider) ? loadRealtimeRoom() : null;
      setRoom(() => kit);
      setToken(kit ? (ticket.token ?? null) : null);
      setHeld({ provider: ticket.provider, role: knownSeatRole(ticket.role), mediaFormat: seatMediaFormat(ticket.mediaFormat, undefined), hostRef: ticket.hostRef });
      dispatch({ type: 'ticket', ticket: { provider: ticket.provider }, kitAvailable: kit !== null });
      join.reset();
    },
    onError: () => dispatch({ type: 'joinFailed' }),
  });
  const problem: JoinProblem | null = join.isError ? joinProblemOf(join.error) : null;
  useAnnounce(phase === 'left' ? t('mobile.lessons.classroom.left') : phase === 'update' ? t('mobile.lessons.classroom.updateTitle') : null);

  const controls = useMemo(() => roomControls(held?.role ?? (host ? 'HOST' : seat === 'watch' ? 'OBSERVER' : 'LEARNER'), seatMediaFormat(held?.mediaFormat, mediaFormat)), [held?.role, held?.mediaFormat, host, seat, mediaFormat]);
  const dropTicket = useCallback(() => {
    setToken(null);
    setHeld(null);
  }, []);
  const dropToken = useCallback(() => setToken(null), []);

  const back = () => {
    if (group) router.replace(host ? '/tutor-services/group-classes' : '/tutor-directory/group-enrolments');
    else if (host) router.replace('/tutor-services/lessons');
    else router.replace('/tutor-directory/lessons');
  };
  // A group room's learner or observer sees only the host: decided by the role the API gave the seat, never by the address.
  const hostOnly = group && isHostOnlySeat(held?.role ?? (host ? 'HOST' : seat === 'watch' ? 'OBSERVER' : 'LEARNER'));
  const backLabel = group ? (host ? 'mobile.groups.room.backTutor' : 'mobile.groups.room.backFamily') : host ? 'mobile.lessons.classroom.backTutor' : 'mobile.lessons.classroom.backFamily';
  const goJoin = () => {
    dispatch({ type: 'join' });
    join.mutate();
  };
  const leaveSimulated = () => {
    dropTicket();
    dispatch({ type: 'leave' });
  };

  const page = (children: ReactNode) => (
    <ScrollView contentContainerStyle={{ gap: spacing[4], paddingBottom: spacing[4] }} keyboardShouldPersistTaps="handled">
      {children}
    </ScrollView>
  );

  if (phase === 'left') {
    return page(
      <>
        <Card accessibilityRole="summary">
          <Text variant="heading">{t('mobile.lessons.classroom.left')}</Text>
          <Text>{t('mobile.lessons.classroom.leftBody')}</Text>
        </Card>
        <Button label={t(backLabel)} onPress={back} />
        {!host && !group ? <ReportLesson bookingId={bookingId} /> : null}
      </>,
    );
  }

  if (phase === 'update') {
    return page(
      <>
        <Card accessibilityRole="alert">
          <Text variant="heading">{t('mobile.lessons.classroom.updateTitle')}</Text>
          <Text>{t('mobile.lessons.classroom.updateBody')}</Text>
        </Card>
        <Button variant="secondary" label={t(backLabel)} onPress={back} />
      </>,
    );
  }

  if ((phase === 'connecting' || phase === 'in') && held) {
    if (isSimulatedProvider(held.provider)) return <SimulatedRoom onLeave={leaveSimulated} />;
    if (Room) {
      return (
        <View style={{ flex: 1, gap: spacing[3] }}>
          {phase === 'connecting' ? (
            <View accessibilityRole="alert" accessibilityLiveRegion="polite" style={{ flexDirection: 'row', gap: spacing[3], alignItems: 'center' }}>
              <ActivityIndicator color={colors.primary} />
              <Text>{t('mobile.lessons.classroom.connecting')}</Text>
            </View>
          ) : null}
          <Room
            token={token ?? ''}
            onTokenTaken={dropToken}
            controls={controls}
            hostOnly={hostOnly}
            hostRef={held.hostRef}
            onConnected={() => dispatch({ type: 'connected' })}
            onFailed={() => {
              dropTicket();
              dispatch({ type: 'connectFailed' });
            }}
            onLeft={() => {
              dropTicket();
              dispatch({ type: 'leave' });
            }}
          />
        </View>
      );
    }
  }

  const busy = phase === 'joining';
  return page(
    <>
      <Card>
        <Text variant="heading">{t('mobile.lessons.classroom.introTitle')}</Text>
        <Text>{t('mobile.lessons.classroom.introBody')}</Text>
        <Text variant="caption">{t('mobile.lessons.classroom.notRecorded')}</Text>
        <Text variant="caption">{t(seat === 'watch' ? 'mobile.lessons.classroom.watchNote' : 'mobile.lessons.classroom.permissionNote')}</Text>
        <Text variant="caption">{t('mobile.lessons.classroom.noChat')}</Text>
        {group ? <Text variant="caption">{t(host ? 'mobile.groups.room.hostNote' : seat === 'watch' ? 'mobile.groups.room.watchOnlyHost' : 'mobile.groups.room.onlyHost')}</Text> : null}
      </Card>
      {phase === 'failed' ? (
        <View style={{ gap: spacing[2] }}>
          {join.isError ? <ProblemBanner error={join.error} fallbackTitle={t('mobile.lessons.classroom.joinFailed')} fallbackBody={t('mobile.tutorDirectory.tryAgain')} /> : <Notice tone="danger" accessibilityRole="alert">{t('mobile.lessons.classroom.connectFailed')}</Notice>}
          {problem === 'notOpen' ? <Text variant="callout" tone="muted">{t('mobile.lessons.classroom.notOpenHint')}</Text> : null}
        </View>
      ) : null}
      <Button label={t(seat === 'watch' ? 'mobile.lessons.join.watch' : host ? 'mobile.lessons.tutor.start' : 'mobile.lessons.join.join')} loading={busy} disabled={busy} onPress={goJoin} />
      <Button variant="secondary" label={t('common.back')} onPress={back} />
      {!host && !group ? <ReportLesson bookingId={bookingId} /> : null}
    </>,
  );
}
