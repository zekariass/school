import { useMutation } from '@tanstack/react-query';
import { router } from 'expo-router';
import { useCallback, useMemo, useReducer, useState, type ComponentType, type ReactNode } from 'react';
import { ActivityIndicator, ScrollView, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { useAnnounce } from '@/lib/a11y/use-announce';
import { classroomReducer, knownSeatRole, roomControls, type SeatRole } from '@/lib/lessons/classroom';
import { useBooking, useLesson } from '@/lib/lessons/queries';
import { joinBooking } from '@/lib/lessons/requests';
import { isRealtimeKitProvider, isSimulatedProvider, joinProblemOf, type JoinProblem } from '@/lib/lessons/rules';
import type { JoinTicket } from '@/lib/lessons/types';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { ReportSheet } from '../moderation/report-sheet';
import { ProblemBanner } from '../problem-banner';
import { Button, Card, Text } from '../ui';

import { loadRealtimeRoom, type RealtimeRoomProps } from './room/load-room';
import { SimulatedRoom } from './room/simulated-room';

/** Which seat the screen asks for: the family's own seat, an observer ("Watch"), or the tutor's (host) seat. */
export type Seat = 'family' | 'watch' | 'tutor';

/** What the screen holds of a seat besides the token: the provider and the seat's role. */
interface Held {
  provider: string | undefined;
  role: SeatRole;
}

/**
 * The online classroom of one lesson. First it explains what is asked (nothing is recorded; the camera and the microphone start off
 * and the system asks only when one is turned on; there is no chat) and waits for Join, which asks the API for a seat. The answer's
 * token is a credential: it is copied out of the mutation (`gcTime: 0`, reset at once) into this component's state, handed once to
 * the provider's kit and dropped by the first way out. The kit (`room/realtime-room.tsx`) is loaded lazily and only here: a phone whose
 * installed app has no kit shows "update the app". A SIMULATED provider shows a placeholder room. Leaving always ends the seat.
 */
export function ClassroomView({ bookingId, seat }: { bookingId: string; seat: Seat }) {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const [phase, dispatch] = useReducer(classroomReducer, 'intro');
  const [held, setHeld] = useState<Held | null>(null);
  // The provider's token: this state is its only home, and it is dropped as soon as the kit has taken it or the seat is gone.
  const [token, setToken] = useState<string | null>(null);
  const [reporting, setReporting] = useState(false);
  const [Room, setRoom] = useState<ComponentType<RealtimeRoomProps> | null>(null);
  const host = seat === 'tutor';
  const family = useBooking(bookingId, !host);
  const lesson = useLesson(bookingId, host);
  const mediaFormat = host ? lesson.data?.mediaFormat : family.data?.mediaFormat;
  const tutorId = family.data?.tutor?.id;

  const join = useMutation({
    gcTime: 0,
    mutationFn: () => joinBooking(bookingId, seat === 'watch'),
    onSuccess: (ticket: JoinTicket) => {
      // The token leaves the mutation's own copy at once; this state is its only home.
      const kit = isRealtimeKitProvider(ticket.provider) ? loadRealtimeRoom() : null;
      setRoom(() => kit);
      setToken(kit ? (ticket.token ?? null) : null);
      setHeld({ provider: ticket.provider, role: knownSeatRole(ticket.role) });
      dispatch({ type: 'ticket', ticket: { provider: ticket.provider }, kitAvailable: kit !== null });
      join.reset();
    },
    onError: () => dispatch({ type: 'joinFailed' }),
  });
  const problem: JoinProblem | null = join.isError ? joinProblemOf(join.error) : null;
  useAnnounce(phase === 'left' ? t('mobile.lessons.classroom.left') : phase === 'update' ? t('mobile.lessons.classroom.updateTitle') : null);

  const controls = useMemo(() => roomControls(held?.role ?? (host ? 'HOST' : seat === 'watch' ? 'OBSERVER' : 'LEARNER'), mediaFormat === 'AUDIO' ? 'AUDIO' : mediaFormat === 'VIDEO' ? 'VIDEO' : undefined), [held?.role, host, seat, mediaFormat]);
  const dropTicket = useCallback(() => {
    setToken(null);
    setHeld(null);
  }, []);
  const dropToken = useCallback(() => setToken(null), []);

  const back = () => {
    if (host) router.replace('/tutor-services/lessons');
    else router.replace('/tutor-directory/lessons');
  };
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
        <Button label={t(host ? 'mobile.lessons.classroom.backTutor' : 'mobile.lessons.classroom.backFamily')} onPress={back} />
        {!host && tutorId ? <Button variant="ghost" label={t('mobile.lessons.classroom.report')} onPress={() => setReporting(true)} /> : null}
        {tutorId ? <ReportSheet target={reporting ? { type: 'TUTOR_PROFILE', id: tutorId, schoolId: null } : null} onClose={() => setReporting(false)} /> : null}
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
        <Button variant="ghost" label={t(host ? 'mobile.lessons.classroom.backTutor' : 'mobile.lessons.classroom.backFamily')} onPress={back} />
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
      </Card>
      {phase === 'failed' ? (
        <View style={{ gap: spacing[2] }}>
          {join.isError ? <ProblemBanner error={join.error} fallbackTitle={t('mobile.lessons.classroom.joinFailed')} fallbackBody={t('mobile.tutorDirectory.tryAgain')} /> : <Text accessibilityRole="alert">{t('mobile.lessons.classroom.connectFailed')}</Text>}
          {problem === 'notOpen' ? <Text variant="caption">{t('mobile.lessons.classroom.notOpenHint')}</Text> : null}
        </View>
      ) : null}
      <Button label={t(seat === 'watch' ? 'mobile.lessons.join.watch' : host ? 'mobile.lessons.tutor.start' : 'mobile.lessons.join.join')} loading={busy} disabled={busy} onPress={goJoin} />
      <Button variant="ghost" label={t('common.back')} onPress={back} />
      {!host && tutorId ? <Button variant="ghost" label={t('mobile.lessons.classroom.report')} onPress={() => setReporting(true)} /> : null}
      {tutorId ? <ReportSheet target={reporting ? { type: 'TUTOR_PROFILE', id: tutorId, schoolId: null } : null} onClose={() => setReporting(false)} /> : null}
    </>,
  );
}
