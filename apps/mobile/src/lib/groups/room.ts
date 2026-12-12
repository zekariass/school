/**
 * The group room is **host-centred** (D64): a learner or an observer sees and hears only the host. No participant list, count,
 * name, join notice or caption exists in the phone's own room screen (it draws tiles itself and never the kit's UI), and for a
 * learner's or observer's seat of a group room this file holds the two locks that follow the provider's presets (Runbook 19.1):
 *
 * 1. **Draw only the host.** The host is the participant whose `customParticipantId` is the `hostRef` of the join answer (the opaque
 *    seat reference the API gave the provider when it minted the host's token). **Nothing else counts: not a preset name, not a
 *    display name.** Without a `hostRef`, or when nobody matches, the room draws nobody (it fails closed) and its tile is "the
 *    tutor" in our own words, never a name the kit sent.
 * 2. **Silence everybody else locally** (`silenceOthers`): the audio and video (and shared screen) of every participant who is not
 *    the host are switched off at the SDK's own flags and on their tracks, now and whenever one joins or the SDK says their media
 *    changed. It never calls the host-only `disableAudio()` / `disableVideo()` / `kick()` (those act on the other person).
 *
 * Whether the room is host-centred is decided by **the role the API gave the seat** (never by the address), so a changed link
 * cannot lift it. Pure and structural, so it is tested with fakes; the same rule as the web's `lib/lessons/classroom-config.ts`.
 */
import type { SeatRole } from '@/lib/lessons/classroom';

/**
 * **The one place that decides whether a participant is the host.** Its `customParticipantId` is the `hostRef` of the join answer.
 * Without a `hostRef`, or without a participant id, nobody is the host.
 */
export function isHostParticipant(participant: { customParticipantId?: string | undefined }, hostRef: string | undefined): boolean {
  return !!hostRef && !!participant.customParticipantId && participant.customParticipantId === hostRef;
}

/** Only the host of the room: every other participant is dropped before anything is drawn (nobody when there is no `hostRef`). */
export const hostOnlyParticipants = <T extends { customParticipantId?: string | undefined }>(participants: readonly T[], hostRef: string | undefined): T[] => participants.filter((participant) => isHostParticipant(participant, hostRef));

/** A learner's or an observer's seat of a group room sees only the host; the host's own seat sees the room it hosts. */
export const isHostOnlySeat = (role: SeatRole): boolean => role !== 'HOST';

// --- the media of everybody but the host -----------------------------------------------------------------------------------------

interface TrackLike {
  enabled?: boolean;
}

/** What `silenceOthers` needs of a remote participant (the SDK's `Participant`). */
export interface RemoteParticipantLike {
  customParticipantId?: string | undefined;
  audioEnabled?: boolean | undefined;
  videoEnabled?: boolean | undefined;
  screenShareEnabled?: boolean | undefined;
  audioTrack?: TrackLike | null | undefined;
  videoTrack?: TrackLike | null | undefined;
  screenShareTracks?: { audio?: TrackLike | null | undefined; video?: TrackLike | null | undefined } | null | undefined;
  setAudioEnabled?: ((enabled: boolean, emitEvent?: boolean) => void) | undefined;
  setVideoEnabled?: ((enabled: boolean, emitEvent?: boolean) => void) | undefined;
  setScreenShareEnabled?: ((enabled: boolean, emitEvent?: boolean) => void) | undefined;
  on?: ((event: string, listener: () => void) => unknown) | undefined;
  removeListener?: ((event: string, listener: () => void) => unknown) | undefined;
}

/** The SDK's map of joined participants (`meeting.participants.joined`). */
export interface JoinedLike {
  toArray(): RemoteParticipantLike[];
  on?: ((event: string, listener: (participant: RemoteParticipantLike) => void) => unknown) | undefined;
  removeListener?: ((event: string, listener: (participant: RemoteParticipantLike) => void) => unknown) | undefined;
}

export const MEDIA_EVENTS = ['audioUpdate', 'videoUpdate', 'screenShareUpdate'] as const;

function switchOff(track: TrackLike | null | undefined): void {
  if (track && track.enabled !== false) track.enabled = false;
}

/**
 * Switches off, locally, the audio, the video and the shared screen of one participant (the SDK's flag **and** the media track, so
 * nothing is heard or drawn from them whichever the platform reads). A failure of the SDK is swallowed: nothing it says is read.
 */
export function silenceParticipant(participant: RemoteParticipantLike): void {
  try {
    if (participant.audioEnabled !== false) participant.setAudioEnabled?.(false, false);
    if (participant.videoEnabled !== false) participant.setVideoEnabled?.(false, false);
    if (participant.screenShareEnabled) participant.setScreenShareEnabled?.(false, false);
  } catch {
    // The SDK's own failure is never read.
  }
  try {
    switchOff(participant.audioTrack);
    switchOff(participant.videoTrack);
    switchOff(participant.screenShareTracks?.audio);
    switchOff(participant.screenShareTracks?.video);
  } catch {
    // A track that cannot be switched off is left to the provider's presets (the first lock).
  }
}

/**
 * The second lock of D64 for a learner's or observer's seat: **locally switch off the audio, the video and the shared screen of every
 * participant who is not the host** (`customParticipantId !== hostRef`; everybody when there is no `hostRef`), now and whenever one joins or
 * the SDK says their media changed (it turns them on again on every update from the provider). Returns the function that removes the
 * listeners. What the SDK does with `setAudioEnabled(false, false)` and `track.enabled = false` on a remote participant in the React Native
 * build (whether the sound really stops, whether the SDK re-enables a track on its own) cannot be seen without a real room: it is one
 * of the checks of the staging gate on a device (docs/as-built/M47b.md, M47-mobile.md).
 */
export function silenceOthers(joined: JoinedLike | null | undefined, hostRef: string | undefined): () => void {
  if (!joined) return () => undefined;
  const watched = new Map<RemoteParticipantLike, () => void>();
  const watch = (participant: RemoteParticipantLike) => {
    if (isHostParticipant(participant, hostRef) || watched.has(participant)) return;
    silenceParticipant(participant);
    const again = () => silenceParticipant(participant);
    for (const event of MEDIA_EVENTS) participant.on?.(event, again);
    watched.set(participant, () => {
      for (const event of MEDIA_EVENTS) participant.removeListener?.(event, again);
    });
  };
  const unwatch = (participant: RemoteParticipantLike) => {
    watched.get(participant)?.();
    watched.delete(participant);
  };
  joined.toArray().forEach(watch);
  joined.on?.('participantJoined', watch);
  joined.on?.('participantLeft', unwatch);
  return () => {
    joined.removeListener?.('participantJoined', watch);
    joined.removeListener?.('participantLeft', unwatch);
    [...watched.keys()].forEach(unwatch);
  };
}
