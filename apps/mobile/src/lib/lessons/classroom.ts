/**
 * What the phone's online classroom (M46) is allowed to do and to leave behind. Pure and free of React Native and of the provider's
 * kit, so every rule is tested with fakes:
 *
 * - **No messaging between participants.** The classroom is built on the kit's headless core only (no ready-made UI: its chat, file
 *   picker, polls, plugins and notes are not in the app at all) and the client is started with those modules switched off.
 *   `ROOM_MODULES` is the second lock after the provider's presets (Runbook 19.1).
 * - **Nothing on before the person chooses it.** The microphone and camera start off (`MEETING_DEFAULTS`); the person turns them on
 *   inside the room and only then does the system ask for permission.
 * - **Leave means leave.** `bindLeave` ends the meeting exactly once on every exit: the Leave button, the kit saying the room is
 *   left, the screen losing focus or being removed (back gesture, a link opened over it), the app staying in the background beyond
 *   a short grace (`BACKGROUND_GRACE_MS`) and the component going away. The token is dropped on the first of them.
 * - **The token is a credential.** It is handed to the kit once (`roomOptions`) and never kept: not in a query, a route, storage or a log.
 */
import type { MediaFormat } from '@/lib/tutor-directory/types';

import type { JoinTicket } from './types';

/** The kit's modules that carry text, files, polls, plugins, recordings or live streams: all off for every seat. */
export const ROOM_MODULES = {
  chat: false,
  poll: false,
  plugin: false,
  recording: false,
  livestream: false,
  connectedMeetings: false,
  tracing: false,
  devTools: { logs: false },
} as const;

/** The camera and the microphone are off until the person turns them on. */
export const MEETING_DEFAULTS = { audio: false, video: false } as const;

/** Options of the kit's hook: no keep-alive service on Android (the lesson ends when the app is left), nothing kept after leaving. */
export const CLIENT_PARAMS = { resetOnLeave: true, keepAliveService: { enabled: false } } as const;

/** How long the app may stay in the background before the seat is given up (the screen also checks on return). */
export const BACKGROUND_GRACE_MS = 30_000;

export interface RoomOptions {
  authToken: string;
  defaults: typeof MEETING_DEFAULTS;
  modules: typeof ROOM_MODULES;
}

/** What the kit is started with: the token, everything off, no module that carries messages. */
export function roomOptions(token: string): RoomOptions {
  return { authToken: token, defaults: MEETING_DEFAULTS, modules: ROOM_MODULES };
}

// --- what a seat may do in the room -------------------------------------------------------------------------------------------------

export type SeatRole = 'HOST' | 'LEARNER' | 'OBSERVER';

export const knownSeatRole = (role: string | undefined): SeatRole => (role === 'HOST' || role === 'OBSERVER' ? role : 'LEARNER');

/**
 * The kind of room the seat is in. The join answer's `mediaFormat` (M46b) is what the room really is, so it wins; the booking's own
 * format is the fallback (an older answer, or before the seat exists). Anything that is not VIDEO or AUDIO is unknown (a video room is assumed by the controls).
 */
export function seatMediaFormat(fromTicket: string | undefined, fromBooking: string | undefined): MediaFormat | undefined {
  for (const candidate of [fromTicket, fromBooking]) {
    if (candidate === 'AUDIO' || candidate === 'VIDEO') return candidate;
  }
  return undefined;
}

export interface RoomControls {
  microphone: boolean;
  camera: boolean;
  /** Whether other people's video is drawn: only in a video lesson (an audio lesson shows names only). */
  showVideo: boolean;
  leave: true;
  chat: false;
  polls: false;
  files: false;
  plugins: false;
  screenShare: false;
  recording: false;
}

/**
 * The controls the room draws. Chat, polls, files, plugins, screen sharing and recording are never drawn, whatever the seat; the
 * camera is not offered in an audio lesson; an observer only watches (no microphone, no camera).
 */
export function roomControls(role: SeatRole, mediaFormat: MediaFormat | undefined): RoomControls {
  const watching = role === 'OBSERVER';
  return { microphone: !watching, camera: !watching && mediaFormat !== 'AUDIO', showVideo: mediaFormat !== 'AUDIO', leave: true, chat: false, polls: false, files: false, plugins: false, screenShare: false, recording: false };
}

// --- the screen's state ---------------------------------------------------------------------------------------------------------------

/**
 * The classroom screen's states. `intro` explains what is asked and what is not recorded; `joining` asks the API for the seat;
 * `connecting` hands the token to the kit; `in` is the room; `left` is the way out; `failed` and `update` are the two honest
 * dead ends (the seat could not be made, or this app version has no kit for the lesson's provider).
 */
export type ClassroomPhase = 'intro' | 'joining' | 'connecting' | 'in' | 'left' | 'failed' | 'update';

export type ClassroomEvent =
  | { type: 'join' }
  | { type: 'ticket'; ticket: Pick<JoinTicket, 'provider'>; kitAvailable: boolean }
  | { type: 'joinFailed' }
  | { type: 'connected' }
  | { type: 'connectFailed' }
  | { type: 'leave' };

/** The next state. Anything that does not apply in the current state is ignored (no state is entered twice, nothing is revived after leaving). */
export function classroomReducer(phase: ClassroomPhase, event: ClassroomEvent): ClassroomPhase {
  switch (event.type) {
    case 'join':
      return phase === 'intro' || phase === 'failed' ? 'joining' : phase;
    case 'ticket':
      if (phase !== 'joining') return phase;
      return event.ticket.provider?.toUpperCase() === 'SIMULATED' ? 'in' : event.ticket.provider?.toUpperCase() === 'REALTIMEKIT' && event.kitAvailable ? 'connecting' : 'update';
    case 'joinFailed':
      return phase === 'joining' ? 'failed' : phase;
    case 'connected':
      return phase === 'connecting' ? 'in' : phase;
    case 'connectFailed':
      return phase === 'connecting' ? 'failed' : phase;
    case 'leave':
      return phase === 'left' ? phase : 'left';
  }
}

/**
 * The kit's `roomLeft` states that end the seat. `disconnected` (a dropped connection the kit reconnects from) and
 * `connected-meeting` (a switch to another meeting) do not: the lesson is only left when the kit says it is over.
 */
export const isTerminalLeaveState = (state: string | undefined): boolean => state !== 'disconnected' && state !== 'connected-meeting';

// --- leaving -----------------------------------------------------------------------------------------------------------------------------

export interface LeavableMeeting {
  leave(): Promise<void> | void;
}

export interface LeaveHooks {
  /** Drops the token and anything else the screen holds about the seat. */
  dropTicket: () => void;
  /** Tells the screen the seat is gone (it then shows "left" and goes back). */
  onLeft: () => void;
}

/**
 * Ties the seat to its exits. `leave` (the Leave button, the kit's own leave event, the screen losing focus, the background
 * grace running out) and `dispose` (the component going away) end the meeting **once**: the token is dropped first, then the
 * kit is asked to leave; whatever the kit says on failure is never read or logged (the seat is gone with the screen).
 */
export function bindLeave(meeting: LeavableMeeting, hooks: LeaveHooks): { leave: () => void; dispose: () => void; left: () => boolean } {
  let done = false;
  const end = (notify: boolean) => {
    if (done) return;
    done = true;
    hooks.dropTicket();
    try {
      void Promise.resolve(meeting.leave()).catch(() => undefined);
    } catch {
      // The seat is gone with the screen whatever the kit says.
    }
    if (notify) hooks.onLeft();
  };
  // `dispose` (the component going away) ends the seat too, but has nobody left to tell.
  return { leave: () => end(true), dispose: () => end(false), left: () => done };
}

export interface BackgroundTimers {
  setTimer: (callback: () => void, ms: number) => unknown;
  clearTimer: (handle: unknown) => void;
  now: () => number;
}

/**
 * The app going to the background. The seat is given up when the app stays there longer than the grace: by a timer while the app
 * can run it, and by the clock when the app comes back (a phone may stop the app before the timer fires). A short trip to the
 * background (a notification, the control centre) keeps the seat. `inactive` (iOS, transient) is not the background.
 */
export function createBackgroundGuard(options: { graceMs: number; timers: BackgroundTimers; onExpire: () => void }) {
  const { graceMs, timers, onExpire } = options;
  let since: number | null = null;
  let handle: unknown = null;
  const stop = () => {
    if (handle !== null) timers.clearTimer(handle);
    handle = null;
  };
  return {
    change(next: 'active' | 'inactive' | 'background' | 'unknown' | 'extension') {
      if (next === 'background') {
        if (since === null) {
          since = timers.now();
          stop();
          handle = timers.setTimer(onExpire, graceMs);
        }
      } else if (next === 'active') {
        const away = since === null ? 0 : timers.now() - since;
        since = null;
        stop();
        if (away > graceMs) onExpire();
      }
    },
    dispose: stop,
  };
}
