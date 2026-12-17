import type { ComponentType } from 'react';

import type { RoomControls } from '@/lib/lessons/classroom';

export interface RealtimeRoomProps {
  /** The provider's token: handed to the kit once and never kept. */
  token: string;
  controls: RoomControls;
  /**
   * A group room's learner or observer seat (decided by the role the API gave the seat, never the address): the room draws only the
   * host, in our own words, and nothing about anybody else (D64).
   */
  hostOnly?: boolean;
  /**
   * The host's seat reference from the join answer (`hostRef`, opaque, not a credential): in a host-only seat the room keeps only the
   * participant whose `customParticipantId` equals it, and silences everybody else. Missing means nobody is drawn (fail closed).
   */
  hostRef?: string | undefined;
  /** Called as soon as the kit has taken the token: the screen drops its own copy. */
  onTokenTaken: () => void;
  onConnected: () => void;
  onFailed: () => void;
  onLeft: () => void;
}

/**
 * Loads the room built on the provider's phone kit, the one place that does. The kit and its native module are required lazily
 * (so their start-up work, such as the global polyfills, happens only when a lesson is opened) and inside a `try`: a phone whose
 * installed app was built before the kit was added has no native module, the load fails, and the screen says "update the app"
 * instead of crashing. Returns null when the kit is not there.
 */
export function loadRealtimeRoom(): ComponentType<RealtimeRoomProps> | null {
  try {
    // eslint-disable-next-line @typescript-eslint/no-require-imports
    const loaded = require('./realtime-room') as { default: ComponentType<RealtimeRoomProps> };
    return loaded.default;
  } catch {
    return null;
  }
}
