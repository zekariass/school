/**
 * The life of one seat in the classroom, from the token to the end, so that **a leave is never lost** (M46 review). Pure: the kit
 * and the screen are handed in, so every ordering is tested with fakes.
 *
 * A leave asked while the kit is still starting or joining (the Leave button, focus lost, the app in the background) is
 * remembered; it is acted on as soon as the meeting exists and again after `join()`: the meeting is ended and nothing is reported
 * as connected. A token is handed to the kit only while the screen is focused; otherwise it is dropped and the screen is told it
 * is left. `dispose` (the component going away) ends the seat without telling a screen that is gone.
 */
import { bindLeave, isTerminalLeaveState, roomOptions, type LeavableMeeting, type RoomOptions } from './classroom';

export interface JoinableMeeting extends LeavableMeeting {
  join(): Promise<void>;
}

export interface RoomSessionDeps<M extends JoinableMeeting> {
  /** Whether the screen is the one in front: a ticket is never handed to the kit from a screen that is not. */
  isFocused: () => boolean;
  /** Starts the kit with the options (the kit's `initMeeting`); undefined when it declined to start. */
  start: (options: RoomOptions) => Promise<M | undefined>;
  /** Listens for the kit saying the room is left; returns the way to stop listening. */
  listen: (meeting: M, onRoomLeft: (state: string | undefined) => void) => () => void;
  /** The screen drops its own copy of the token. Idempotent. */
  onTokenTaken: () => void;
  onConnected: () => void;
  onFailed: () => void;
  onLeft: () => void;
}

export function createRoomSession<M extends JoinableMeeting>(deps: RoomSessionDeps<M>) {
  let requested = false;
  let disposed = false;
  let bound: ReturnType<typeof bindLeave> | null = null;
  let stopListening: (() => void) | null = null;

  const release = () => {
    stopListening?.();
    stopListening = null;
    bound?.dispose();
  };
  const gone = () => disposed || requested || bound?.left() === true;

  return {
    async begin(token: string): Promise<void> {
      if (!deps.isFocused()) {
        requested = true;
        deps.onTokenTaken();
        deps.onLeft();
        return;
      }
      const options = roomOptions(token);
      // The token is in `options` now: the screen's own copy goes.
      deps.onTokenTaken();
      try {
        const meeting = await deps.start(options);
        if (!meeting) throw new Error('start');
        const own = bindLeave(meeting, { dropTicket: deps.onTokenTaken, onLeft: deps.onLeft });
        bound = own;
        stopListening = deps.listen(meeting, (state) => {
          if (isTerminalLeaveState(state)) own.leave();
        });
        if (gone()) {
          release();
          return;
        }
        await meeting.join();
        if (gone()) {
          release();
          return;
        }
        deps.onConnected();
      } catch {
        const wasGone = gone();
        release();
        if (!wasGone) deps.onFailed();
      }
    },
    /** The Leave button, focus lost, the background grace: ends the seat now, or as soon as it exists. */
    leave(): void {
      if (bound) {
        bound.leave();
        return;
      }
      if (requested || disposed) return;
      requested = true;
      deps.onTokenTaken();
      deps.onLeft();
    },
    dispose(): void {
      disposed = true;
      release();
    },
  };
}
