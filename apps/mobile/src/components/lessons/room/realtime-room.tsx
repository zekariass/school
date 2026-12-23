import { MediaStream, RTCView } from '@cloudflare/react-native-webrtc';
import { RealtimeKitProvider, useRealtimeKitClient, useRealtimeKitMeeting, useRealtimeKitSelector } from '@cloudflare/realtimekit-react-native';
import type RealtimeKitClient from '@cloudflare/realtimekit';
import { useFocusEffect, useNavigation } from 'expo-router';
import { SymbolView, type SymbolViewProps } from 'expo-symbols';
import { activateKeepAwakeAsync, deactivateKeepAwake } from 'expo-keep-awake';
import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { AppState, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { hostOnlyParticipants, silenceOthers, type JoinedLike } from '@/lib/groups/room';
import { BACKGROUND_GRACE_MS, CLIENT_PARAMS, createBackgroundGuard } from '@/lib/lessons/classroom';
import { createRoomSession } from '@/lib/lessons/room-session';
import { initialsOf } from '@/lib/people/avatar';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Button, Text } from '../../ui';

import type { RealtimeRoomProps } from './load-room';

/**
 * The online classroom on the provider's core SDK (`@cloudflare/realtimekit-react-native`, with `@cloudflare/react-native-webrtc`
 * for the picture): our own small screen, no ready-made UI, so there is no chat, file picker, poll, plugin, note or recording
 * control anywhere in it, and the client is started with those modules off (`ROOM_MODULES`). Only this file imports the kit, and
 * `load-room.ts` loads it lazily, so a phone whose installed app lacks the native module shows "update the app" instead of failing.
 *
 * The token arrives as a prop, is handed to the kit once and is cleared from the ref at once; it is never stored, logged or put
 * in a route. The seat ends exactly once on every exit (`createRoomSession`, which never loses a leave asked while the kit is starting): the Leave button, the kit's own `roomLeft`, the screen losing
 * focus or being removed, the app staying in the background beyond the grace, and this component going away. The camera and the
 * microphone start off; the system asks for them only when the person turns one on. Nothing the kit says is read or logged here.
 */
export default function RealtimeRoom({ token, controls, hostOnly = false, hostRef, onTokenTaken, onConnected, onFailed, onLeft }: RealtimeRoomProps) {
  const [meeting, initMeeting] = useRealtimeKitClient(CLIENT_PARAMS);
  const navigation = useNavigation();
  const tokenRef = useRef<string>(token);
  const sessionRef = useRef<ReturnType<typeof createRoomSession<RealtimeKitClient>> | null>(null);
  const callbacks = useRef({ onTokenTaken, onConnected, onFailed, onLeft });
  // Kept current for the long-running start below (declared first, so it runs first).
  useEffect(() => {
    callbacks.current = { onTokenTaken, onConnected, onFailed, onLeft };
  });

  // The whole life of the seat is `createRoomSession` (lib/lessons/room-session.ts, tested with fakes): a leave asked while the kit
  // is still starting or joining is not lost, and the token goes to the kit only while this screen is the one in front. The app does
  // not run under React's StrictMode, so this effect runs once per mount.
  useEffect(() => {
    const session = createRoomSession<RealtimeKitClient>({
      isFocused: () => navigation.isFocused(),
      start: (options) => initMeeting(options),
      listen: (created, onRoomLeft) => {
        const handler = ({ state }: { state: string }) => onRoomLeft(state);
        created.self.on('roomLeft', handler);
        return () => created.self.removeListener('roomLeft', handler);
      },
      onTokenTaken: () => {
        tokenRef.current = '';
        callbacks.current.onTokenTaken();
      },
      onConnected: () => callbacks.current.onConnected(),
      onFailed: () => callbacks.current.onFailed(),
      onLeft: () => callbacks.current.onLeft(),
    });
    sessionRef.current = session;
    void session.begin(tokenRef.current);
    return () => {
      tokenRef.current = '';
      session.dispose();
    };
    // The token, the navigation and the kit's hook are read once: a second start would make a second seat.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  const leave = useCallback(() => sessionRef.current?.leave(), []);

  // Losing focus (a link opened over the screen, another screen pushed) ends the seat.
  useFocusEffect(useCallback(() => () => leave(), [leave]));

  // The app in the background beyond the grace ends the seat (also checked on return: the phone may stop the app first).
  useEffect(() => {
    const guard = createBackgroundGuard({
      graceMs: BACKGROUND_GRACE_MS,
      timers: { setTimer: (callback, ms) => setTimeout(callback, ms), clearTimer: (handle) => clearTimeout(handle as ReturnType<typeof setTimeout>), now: () => Date.now() },
      onExpire: leave,
    });
    const subscription = AppState.addEventListener('change', (next) => guard.change(next));
    return () => {
      subscription.remove();
      guard.dispose();
    };
  }, [leave]);

  // The screen stays on while the lesson runs.
  useEffect(() => {
    void activateKeepAwakeAsync('lesson').catch(() => undefined);
    return () => {
      void deactivateKeepAwake('lesson').catch(() => undefined);
    };
  }, []);

  return (
    <RealtimeKitProvider value={meeting}>
      <RoomBody controls={controls} hostOnly={hostOnly} hostRef={hostRef} onLeave={leave} />
    </RealtimeKitProvider>
  );
}

function RoomBody({ controls, hostOnly, hostRef, onLeave }: { controls: RealtimeRoomProps['controls']; hostOnly: boolean; hostRef: string | undefined; onLeave: () => void }) {
  const t = useTranslations();
  const { colors, radiusRoles, spacing } = useAppTheme();
  const self = useRealtimeKitSelector((m) => m.self);
  const joined = useRealtimeKitSelector((m) => m.participants.joined);
  const { meeting } = useRealtimeKitMeeting();
  const [mediaProblem, setMediaProblem] = useState(false);
  // A group room's learner or observer sees only the host (D64): everybody else is dropped here, before anything is drawn (no tile, count, name or notice).
  const everyone = Array.from(joined.values());
  const others = hostOnly ? hostOnlyParticipants(everyone, hostRef) : everyone;

  // The second lock of D64: everybody but the host is switched off locally (audio, video, shared screen), now and on every join and media
  // update, so nothing of them is heard or drawn even if the provider's preset let it through. Nobody is the host without a `hostRef`.
  useEffect(() => {
    if (!hostOnly) return undefined;
    return silenceOthers(meeting.participants.joined as unknown as JoinedLike, hostRef);
  }, [meeting, hostOnly, hostRef]);

  const toggleMicrophone = async () => {
    setMediaProblem(false);
    try {
      if (self.audioEnabled) await meeting.self.disableAudio();
      else await meeting.self.enableAudio();
    } catch {
      // Permission refused or no device: said in the app's own words, never the kit's.
      setMediaProblem(true);
    }
  };
  const toggleCamera = async () => {
    setMediaProblem(false);
    try {
      if (self.videoEnabled) await meeting.self.disableVideo();
      else await meeting.self.enableVideo();
    } catch {
      setMediaProblem(true);
    }
  };

  return (
    <View style={{ flex: 1, gap: spacing[3] }}>
      <Text variant="heading" accessibilityRole="header">
        {t('mobile.lessons.classroom.people')}
      </Text>
      <View accessibilityLabel={t('mobile.lessons.classroom.people')} style={{ flex: 1, flexDirection: 'row', flexWrap: 'wrap', alignContent: 'flex-start', gap: spacing[3] }}>
        {others.length === 0 ? (
          <View style={{ flex: 1, alignItems: 'center', justifyContent: 'center', borderRadius: radiusRoles.card, backgroundColor: colors.card, borderWidth: 1, borderColor: colors.border }}>
            <Text tone="muted" accessibilityRole="summary" style={{ textAlign: 'center' }}>
              {t(hostOnly ? 'mobile.groups.room.waiting' : 'mobile.lessons.classroom.waiting')}
            </Text>
          </View>
        ) : (
          others.map((participant) => (
            // In a host-only seat the tile is "the tutor" in our own words, whatever name the kit holds.
            <Tile key={participant.id} name={hostOnly ? t('mobile.groups.room.tutor') : participant.name} track={controls.showVideo && participant.videoEnabled ? participant.videoTrack : undefined} audioOn={participant.audioEnabled} />
          ))
        )}
      </View>
      {controls.camera || controls.microphone ? <SelfTile name={self.name} track={controls.camera && self.videoEnabled ? self.videoTrack : undefined} /> : null}
      {mediaProblem ? (
        <Text variant="caption" tone="destructive" accessibilityRole="alert">
          {t('mobile.lessons.classroom.mediaProblem')}
        </Text>
      ) : null}
      <View style={{ gap: spacing[2] }}>
        {controls.microphone ? <Button variant="secondary" label={t(self.audioEnabled ? 'mobile.lessons.classroom.micOff' : 'mobile.lessons.classroom.micOn')} onPress={() => void toggleMicrophone()} /> : null}
        {controls.camera ? <Button variant="secondary" label={t(self.videoEnabled ? 'mobile.lessons.classroom.cameraOff' : 'mobile.lessons.classroom.cameraOn')} onPress={() => void toggleCamera()} /> : null}
        <Button variant="destructive" label={t('mobile.lessons.classroom.leave')} onPress={onLeave} />
      </View>
    </View>
  );
}

type KitTrack = ConstructorParameters<typeof MediaStream>[0];

/** The picture of one track: a stream made from the track, drawn by the native view. */
function Video({ track }: { track: unknown }) {
  const url = useMemo(() => new MediaStream([track] as unknown as KitTrack).toURL(), [track]);
  return <RTCView streamURL={url} objectFit="cover" style={{ flex: 1 }} />;
}

function Tile({ name, track, audioOn }: { name: string; track: unknown; audioOn: boolean }) {
  const t = useTranslations();
  const { colors, radiusRoles, spacing } = useAppTheme();
  return (
    <View
      accessible
      accessibilityLabel={`${name}. ${t(audioOn ? 'mobile.lessons.classroom.speaking' : 'mobile.lessons.classroom.muted')}`}
      style={{ flexGrow: 1, flexBasis: '45%', minHeight: 160, overflow: 'hidden', borderRadius: radiusRoles.card, borderWidth: 1, borderColor: colors.border, backgroundColor: colors.card, alignItems: 'center', justifyContent: 'center' }}>
      {track ? (
        <Video track={track} />
      ) : (
        <View style={{ alignItems: 'center', gap: spacing[2] }}>
          <View style={{ width: 44, height: 44, borderRadius: radiusRoles.control, alignItems: 'center', justifyContent: 'center', backgroundColor: colors.primarySoft }}>
            <Text variant="heading" style={{ color: colors.brand }}>
              {initialsOf(name)}
            </Text>
          </View>
        </View>
      )}
      <View style={{ position: 'absolute', left: spacing[2], bottom: spacing[2], right: spacing[2], flexDirection: 'row', alignItems: 'center', gap: spacing[1], justifyContent: track ? 'flex-start' : 'center' }}>
        <View style={{ flexDirection: 'row', alignItems: 'center', gap: spacing[1], paddingHorizontal: spacing[2], borderRadius: radiusRoles.tag, backgroundColor: colors.card }}>
          <Text variant="caption" dense numberOfLines={1} style={{ flexShrink: 1 }}>
            {name}
          </Text>
          <View accessibilityElementsHidden importantForAccessibility="no-hide-descendants">
            <SymbolView name={{ ios: audioOn ? 'mic.fill' : 'mic.slash', android: audioOn ? 'mic' : 'mic_off', web: audioOn ? 'mic' : 'mic_off' } as SymbolViewProps['name']} size={14} tintColor={audioOn ? colors.success : colors.mutedForeground} />
          </View>
        </View>
      </View>
    </View>
  );
}

function SelfTile({ name, track }: { name: string; track: unknown }) {
  const { colors, radiusRoles } = useAppTheme();
  return (
    <View accessible accessibilityLabel={name} style={{ height: 110, overflow: 'hidden', borderRadius: radiusRoles.card, borderWidth: 1, borderColor: colors.border, backgroundColor: colors.card, alignItems: 'center', justifyContent: 'center' }}>
      {track ? <Video track={track} /> : <Text variant="label">{name}</Text>}
    </View>
  );
}
