import { describe, expect, it } from 'vitest';

import { NON_HOST_PRESET, hostOnlyParticipants, isHostOnlySeat, isHostParticipant } from './room';

const person = (id: string, presetName: string | undefined, name = `Name ${id}`) => ({ id, name, presetName });

describe('the group room is host-centred (D64)', () => {
  const host = person('h', 'group_host');
  const learner = person('l1', 'group_learner_video');
  const learnerTwo = person('l2', 'Group learner, audio');
  const observer = person('o', 'group_observer');
  const stranger = person('s', undefined);
  const everyone = [learner, host, learnerTwo, observer, stranger];

  it('keeps only the host in a learner\'s or an observer\'s view', () => {
    expect(hostOnlyParticipants(everyone, 'group_learner_video')).toEqual([host]);
    expect(hostOnlyParticipants(everyone, 'group_observer')).toEqual([host]);
  });

  it('draws nobody when the host is not there yet (never another learner in their place)', () => {
    expect(hostOnlyParticipants([learner, learnerTwo, observer], 'group_learner_video')).toEqual([]);
    expect(hostOnlyParticipants([], undefined)).toEqual([]);
  });

  it('never takes a participant without a preset for the host', () => {
    expect(isHostParticipant({ presetName: undefined }, 'group_learner_video')).toBe(false);
    expect(isHostParticipant({ presetName: '' }, 'group_learner_video')).toBe(false);
  });

  it('never takes the seat\'s own preset for the host, whatever it is called', () => {
    expect(isHostParticipant({ presetName: 'custom_seat' }, 'custom_seat')).toBe(false);
    expect(isHostParticipant({ presetName: 'custom_host' }, 'custom_seat')).toBe(true);
  });

  it('reads the Runbook\'s names of the learner, observer, viewer and student presets as not the host', () => {
    for (const name of ['group_learner_video', 'Group learner, audio', 'group_observer', 'Webinar viewer', 'student']) {
      expect(NON_HOST_PRESET.test(name), name).toBe(true);
      expect(isHostParticipant({ presetName: name }, undefined), name).toBe(false);
    }
    for (const name of ['group_host', 'Group host', 'tutor']) expect(isHostParticipant({ presetName: name }, 'group_learner_video'), name).toBe(true);
  });

  it('leaves the filter off for the host\'s own seat and on for every other', () => {
    expect(isHostOnlySeat('HOST')).toBe(false);
    expect(isHostOnlySeat('LEARNER')).toBe(true);
    expect(isHostOnlySeat('OBSERVER')).toBe(true);
  });
});
