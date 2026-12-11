/**
 * The group room is **host-centred** (D64): a learner or an observer sees and hears only the host. No participant list, count,
 * name, join notice or caption exists in the phone's own room screen (it draws tiles itself and never the kit's UI), and for a
 * learner's or observer's seat of a group room this file is the second lock after the provider's presets (Runbook 19.1): the room
 * draws **only the host's tile** and gives it our own word ("the tutor"), never a name the kit sent. Whether the room is host-centred is
 * decided by **the role the API gave the seat** (never by the address), so a changed link cannot lift it. Pure, so it is tested with
 * fakes; the same rule as the web's `lib/lessons/classroom-config.ts` (`isHostParticipant`).
 */
import type { SeatRole } from '@/lib/lessons/classroom';

/** Preset names that belong to a learner's or an observer's seat (the Runbook's names: "Group learner, video", "Group observer"). */
export const NON_HOST_PRESET = /learner|observer|viewer|student/i;

/**
 * **The one place that decides whether a participant is the host.** (When the API's join answer carries the host's opaque seat reference, only this function changes:
 * keep the participant whose custom id equals it and nobody if it is absent.) Whether a participant is the room's host, as far as the phone can tell: its preset is not this seat's own and does not read as a
 * learner's or an observer's. The provider's presets decide who is hidden (the first lock, verified at the staging gate, Runbook
 * 19.4); this keeps anything else out of the room. A participant without a preset is never the host.
 */
export function isHostParticipant(participant: { presetName?: string | undefined }, selfPreset: string | undefined): boolean {
  const name = participant.presetName;
  if (!name) return false;
  if (selfPreset !== undefined && name === selfPreset) return false;
  return !NON_HOST_PRESET.test(name);
}

/** Only the host of the room: every other participant is dropped before anything is drawn. */
export const hostOnlyParticipants = <T extends { presetName?: string | undefined }>(participants: readonly T[], selfPreset: string | undefined): T[] => participants.filter((participant) => isHostParticipant(participant, selfPreset));

/** A learner's or an observer's seat of a group room sees only the host; the host's own seat sees the room it hosts. */
export const isHostOnlySeat = (role: SeatRole): boolean => role !== 'HOST';
