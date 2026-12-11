import { MediaStream, RTCView } from '@cloudflare/react-native-webrtc';
import { RealtimeKitProvider, useRealtimeKitClient, useRealtimeKitMeeting, useRealtimeKitSelector } from '@cloudflare/realtimekit-react-native';
import { useFocusEffect } from 'expo-router';
import { activateKeepAwakeAsync, deactivateKeepAwake } from 'expo-keep-awake';
import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { AppState, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { BACKGROUND_GRACE_MS, CLIENT_PARAMS, bindLeave, createBackgroundGuard, isTerminalLeaveState, roomOptions } from '@/lib/lessons/classroom';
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
 * in a route. The seat ends exactly once on every exit (`bindLeave`): the Leave button, the kit's own `roomLeft`, the screen losing
 * focus or being removed, the app staying in the background beyond the grace, and this component going away. The camera and the
 * microphone start off; the system asks for them only when the person turns one on. Nothing the kit says is read or logged here.
 */
export default function RealtimeRoom({ token, controls, onTokenTaken, onConnected, onFailed, onLeft }: RealtimeRoomProps) {
  const [meeting, initMeeting] = useRealtimeKitClient(CLIENT_PARAMS);
  const tokenRef = useRef<string>(token);
  const leaveRef = useRef<{ leave: () => void; dispose: () => void } | null>(null);
  const callbacks = useRef({ onTokenTaken, onConnected, onFailed, onLeft });
  // Kept current for the long-running start below (declared first, so it runs first).
  useEffect(() => {
    callbacks.current = { onTokenTaken, onConnected, onFailed, onLeft };
  });

  // Start the kit once with the token, then join. `alive` is false once the component is gone (a start that finishes after that
  // leaves at once); `started` keeps a repeated effect run (development) from making a second seat.
  const alive = useRef(true);
  const started = useRef(false);
  useEffect(() => {
    alive.current = true;
    if (!started.current) {
      started.current = true;
      void (async () => {
        try {
          const options = roomOptions(tokenRef.current);
          tokenRef.current = '';
          // The screen drops its own copy of the token now: the kit holds the only one from here.
          callbacks.current.onTokenTaken();
          const created = await initMeeting(options);
          if (!created) throw new Error('init');
          const bound = bindLeave(created, { dropTicket: () => (tokenRef.current = ''), onLeft: () => callbacks.current.onLeft() });
          const onRoomLeft = ({ state }: { state: string }) => {
            if (isTerminalLeaveState(state)) bound.leave();
          };
          created.self.on('roomLeft', onRoomLeft);
          leaveRef.current = {
            leave: bound.leave,
            dispose: () => {
              created.self.removeListener('roomLeft', onRoomLeft);
              bound.dispose();
            },
          };
          if (!alive.current) {
            leaveRef.current.dispose();
            return;
          }
          await created.join();
          if (!alive.current) {
            leaveRef.current.dispose();
            return;
          }
          callbacks.current.onConnected();
        } catch {
          tokenRef.current = '';
          leaveRef.current?.dispose();
          if (alive.current) callbacks.current.onFailed();
        }
      })();
    }
    return () => {
      alive.current = false;
      tokenRef.current = '';
      leaveRef.current?.dispose();
    };
    // The token and the kit's hook are read once: a second start would make a second seat.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  const leave = useCallback(() => leaveRef.current?.leave(), []);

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
      <RoomBody controls={controls} onLeave={leave} />
    </RealtimeKitProvider>
  );
}

function RoomBody({ controls, onLeave }: { controls: RealtimeRoomProps['controls']; onLeave: () => void }) {
  const t = useTranslations();
  const { colors, radii, spacing } = useAppTheme();
  const self = useRealtimeKitSelector((m) => m.self);
  const joined = useRealtimeKitSelector((m) => m.participants.joined);
  const { meeting } = useRealtimeKitMeeting();
  const [mediaProblem, setMediaProblem] = useState(false);
  const others = Array.from(joined.values());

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
      <View accessibilityLabel={t('mobile.lessons.classroom.people')} style={{ flex: 1, gap: spacing[2] }}>
        {others.length === 0 ? (
          <View style={{ flex: 1, alignItems: 'center', justifyContent: 'center', borderRadius: radii['2xl'], backgroundColor: colors.muted }}>
            <Text tone="muted" accessibilityRole="summary" style={{ textAlign: 'center' }}>
              {t('mobile.lessons.classroom.waiting')}
            </Text>
          </View>
        ) : (
          others.map((participant) => <Tile key={participant.id} name={participant.name} track={participant.videoEnabled ? participant.videoTrack : undefined} audioOn={participant.audioEnabled} />)
        )}
      </View>
      {controls.camera || controls.microphone ? <SelfTile name={self.name} track={self.videoEnabled ? self.videoTrack : undefined} /> : null}
      {mediaProblem ? (
        <Text variant="caption" tone="destructive" accessibilityRole="alert">
          {t('mobile.lessons.classroom.mediaProblem')}
        </Text>
      ) : null}
      <View style={{ gap: spacing[2] }}>
        {controls.microphone ? <Button variant="ghost" label={t(self.audioEnabled ? 'mobile.lessons.classroom.micOff' : 'mobile.lessons.classroom.micOn')} onPress={() => void toggleMicrophone()} /> : null}
        {controls.camera ? <Button variant="ghost" label={t(self.videoEnabled ? 'mobile.lessons.classroom.cameraOff' : 'mobile.lessons.classroom.cameraOn')} onPress={() => void toggleCamera()} /> : null}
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
  const { colors, radii, spacing } = useAppTheme();
  return (
    <View
      accessible
      accessibilityLabel={`${name}. ${t(audioOn ? 'mobile.lessons.classroom.speaking' : 'mobile.lessons.classroom.muted')}`}
      style={{ flex: 1, minHeight: 120, overflow: 'hidden', borderRadius: radii['2xl'], backgroundColor: colors.muted, alignItems: 'center', justifyContent: 'center' }}>
      {track ? <Video track={track} /> : <Text variant="heading">{name}</Text>}
      <View style={{ position: 'absolute', left: spacing[2], bottom: spacing[2], paddingHorizontal: spacing[2], borderRadius: radii.full, backgroundColor: colors.card }}>
        <Text variant="caption" dense>
          {name}
        </Text>
      </View>
    </View>
  );
}

function SelfTile({ name, track }: { name: string; track: unknown }) {
  const { colors, radii } = useAppTheme();
  return (
    <View accessible accessibilityLabel={name} style={{ height: 110, overflow: 'hidden', borderRadius: radii['2xl'], backgroundColor: colors.muted, alignItems: 'center', justifyContent: 'center' }}>
      {track ? <Video track={track} /> : <Text variant="label">{name}</Text>}
    </View>
  );
}
