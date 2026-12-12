import { describe, expect, it } from 'vitest';

import { MEDIA_EVENTS, hostOnlyParticipants, isHostOnlySeat, isHostParticipant, silenceOthers, silenceParticipant, type JoinedLike, type RemoteParticipantLike } from './room';

const HOST = 'seat-ref-of-the-host';
const person = (id: string, customParticipantId: string | undefined, name = `Name ${id}`) => ({ id, name, customParticipantId });

describe('the group room is host-centred (D64): the host is the participant with the host\'s seat reference', () => {
  const host = person('h', HOST);
  const learner = person('l1', 'seat-l1');
  const learnerTwo = person('l2', 'seat-l2');
  const stranger = person('s', undefined);
  const everyone = [learner, host, learnerTwo, stranger];

  it('keeps only the participant whose customParticipantId is the hostRef', () => {
    expect(hostOnlyParticipants(everyone, HOST)).toEqual([host]);
  });

  it('draws nobody without a hostRef (it fails closed)', () => {
    expect(hostOnlyParticipants(everyone, undefined)).toEqual([]);
    expect(hostOnlyParticipants(everyone, '')).toEqual([]);
  });

  it('draws nobody when no participant matches, never another learner in the host\'s place', () => {
    expect(hostOnlyParticipants([learner, learnerTwo, stranger], HOST)).toEqual([]);
    expect(hostOnlyParticipants([], HOST)).toEqual([]);
  });

  it('never takes a participant without an id for the host, even when the hostRef is empty or the ids are both missing', () => {
    expect(isHostParticipant({ customParticipantId: undefined }, HOST)).toBe(false);
    expect(isHostParticipant({ customParticipantId: '' }, '')).toBe(false);
    expect(isHostParticipant({ customParticipantId: undefined }, undefined)).toBe(false);
  });

  it('counts nothing else: not a preset name, not a display name', () => {
    expect(isHostParticipant({ customParticipantId: undefined, presetName: 'group_host', name: HOST } as never, HOST)).toBe(false);
    expect(isHostParticipant({ customParticipantId: 'other', presetName: 'group_host' } as never, HOST)).toBe(false);
    expect(isHostParticipant({ customParticipantId: HOST, presetName: 'group_learner_video' } as never, HOST)).toBe(true);
  });

  it('leaves the filter off for the host\'s own seat and on for every other', () => {
    expect(isHostOnlySeat('HOST')).toBe(false);
    expect(isHostOnlySeat('LEARNER')).toBe(true);
    expect(isHostOnlySeat('OBSERVER')).toBe(true);
  });
});

type Fake = RemoteParticipantLike & { calls: string[]; listeners: Map<string, (() => void)[]>; fire(event: string): void };

function fake(id: string, over: Partial<RemoteParticipantLike> = {}): Fake {
  const calls: string[] = [];
  const listeners = new Map<string, (() => void)[]>();
  return {
    customParticipantId: id,
    audioEnabled: true,
    videoEnabled: true,
    screenShareEnabled: true,
    audioTrack: { enabled: true },
    videoTrack: { enabled: true },
    screenShareTracks: { audio: { enabled: true }, video: { enabled: true } },
    setAudioEnabled: (value, emit) => calls.push(`audio:${value}:${emit}`),
    setVideoEnabled: (value, emit) => calls.push(`video:${value}:${emit}`),
    setScreenShareEnabled: (value, emit) => calls.push(`screen:${value}:${emit}`),
    on: (event, listener) => listeners.set(event, [...(listeners.get(event) ?? []), listener]),
    removeListener: (event, listener) => listeners.set(event, (listeners.get(event) ?? []).filter((candidate) => candidate !== listener)),
    ...over,
    calls,
    listeners,
    fire: (event) => (listeners.get(event) ?? []).forEach((listener) => listener()),
  };
}

function joinedOf(initial: RemoteParticipantLike[]): JoinedLike & { add(p: RemoteParticipantLike): void; remove(p: RemoteParticipantLike): void; count(event: string): number } {
  const list = [...initial];
  const handlers = new Map<string, ((p: RemoteParticipantLike) => void)[]>();
  return {
    toArray: () => [...list],
    on: (event, handler) => handlers.set(event, [...(handlers.get(event) ?? []), handler]),
    removeListener: (event, handler) => handlers.set(event, (handlers.get(event) ?? []).filter((candidate) => candidate !== handler)),
    add: (p) => {
      list.push(p);
      (handlers.get('participantJoined') ?? []).forEach((handler) => handler(p));
    },
    remove: (p) => {
      list.splice(list.indexOf(p), 1);
      (handlers.get('participantLeft') ?? []).forEach((handler) => handler(p));
    },
    count: (event) => (handlers.get(event) ?? []).length,
  };
}

describe('everybody but the host is switched off locally', () => {
  it('switches off the audio, the video, the shared screen and their tracks', () => {
    const other = fake('x');
    silenceParticipant(other);
    expect(other.calls).toEqual(['audio:false:false', 'video:false:false', 'screen:false:false']);
    expect(other.audioTrack?.enabled).toBe(false);
    expect(other.videoTrack?.enabled).toBe(false);
    expect(other.screenShareTracks?.audio?.enabled).toBe(false);
    expect(other.screenShareTracks?.video?.enabled).toBe(false);
  });

  it('silences every participant already there but the host, and never touches the host', () => {
    const host = fake(HOST);
    const a = fake('a');
    const b = fake('b');
    silenceOthers(joinedOf([a, host, b]), HOST);
    expect(a.calls.length).toBe(3);
    expect(b.calls.length).toBe(3);
    expect(host.calls).toEqual([]);
    expect(host.audioTrack?.enabled).toBe(true);
    expect(host.videoTrack?.enabled).toBe(true);
  });

  it('silences EVERYBODY when there is no hostRef (it fails closed: nobody is the host)', () => {
    const a = fake('a');
    const host = fake(HOST);
    silenceOthers(joinedOf([a, host]), undefined);
    expect(a.calls.length).toBe(3);
    expect(host.calls.length).toBe(3);
    expect(host.audioTrack?.enabled).toBe(false);
  });

  it('silences a participant who joins later, and again on every media update (the SDK turns media on again)', () => {
    const joined = joinedOf([]);
    silenceOthers(joined, HOST);
    const late = fake('late');
    joined.add(late);
    expect(late.calls.length).toBe(3);
    late.audioTrack = { enabled: true };
    late.audioEnabled = true;
    late.calls.length = 0;
    late.fire('audioUpdate');
    expect(late.calls).toContain('audio:false:false');
    expect(late.audioTrack.enabled).toBe(false);
    for (const event of MEDIA_EVENTS) expect(late.listeners.get(event)?.length).toBe(1);
  });

  it('does not watch the host who joins', () => {
    const joined = joinedOf([]);
    silenceOthers(joined, HOST);
    const host = fake(HOST);
    joined.add(host);
    expect(host.calls).toEqual([]);
    expect(host.listeners.size).toBe(0);
  });

  it('removes every listener when the room goes, and when a participant leaves', () => {
    const joined = joinedOf([]);
    const stop = silenceOthers(joined, HOST);
    const a = fake('a');
    const b = fake('b');
    joined.add(a);
    joined.add(b);
    joined.remove(a);
    for (const event of MEDIA_EVENTS) expect(a.listeners.get(event)).toEqual([]);
    stop();
    for (const event of MEDIA_EVENTS) expect(b.listeners.get(event)).toEqual([]);
    expect(joined.count('participantJoined')).toBe(0);
    expect(joined.count('participantLeft')).toBe(0);
  });

  it('swallows the SDK\'s failures (nothing it says is read) and still switches the tracks off', () => {
    const broken = fake('x', {
      setAudioEnabled: () => {
        throw new Error('sdk');
      },
    });
    expect(() => silenceParticipant(broken)).not.toThrow();
    expect(broken.audioTrack?.enabled).toBe(false);
    expect(() => silenceOthers(undefined, HOST)()).not.toThrow();
  });

  it('leaves alone media that is already off', () => {
    const quiet = fake('q', { audioEnabled: false, videoEnabled: false, screenShareEnabled: false });
    silenceParticipant(quiet);
    expect(quiet.calls).toEqual([]);
  });
});
