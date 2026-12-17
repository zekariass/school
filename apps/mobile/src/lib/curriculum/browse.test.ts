import { describe, expect, it } from 'vitest';

import {
  BROWSE_START,
  browseStep,
  canStepBack,
  crumbs,
  currentTopic,
  isOpenable,
  listsObjectives,
  openTopic,
  parentTopicId,
  pickLevel,
  pickSubject,
  pickVersion,
  soleVersion,
  stepBack,
  topicHint,
  usableVersions,
} from './browse';
import type { BrowseLevel, BrowseSubject, BrowseTopic, BrowseVersion } from './types';

const topic = (id: string, over: Partial<BrowseTopic> = {}): BrowseTopic => ({
  id,
  title: { en: `Topic ${id}`, am: `ርዕስ ${id}` },
  subjectId: 's1',
  levelId: 'l1',
  sequence: 1,
  hasChildren: false,
  objectiveCount: 0,
  ...over,
});

const version = (id: string, effectiveToday: boolean): BrowseVersion =>
  ({ id, name: `Curriculum ${id}`, versionLabel: `v${id}`, effectiveToday, status: 'ACTIVE', effectiveFrom: '2025-01-01', educationSystem: {} }) as unknown as BrowseVersion;

describe('the steps of the browse tree', () => {
  it('goes version, subject, grade, topics', () => {
    expect(browseStep(BROWSE_START)).toBe('version');
    const v = pickVersion('v1');
    expect(browseStep(v)).toBe('subject');
    const s = pickSubject(v, 's1');
    expect(browseStep(s)).toBe('level');
    const l = pickLevel(s, 'l1');
    expect(browseStep(l)).toBe('topics');
    expect(browseStep(openTopic(l, topic('t1')))).toBe('topics');
  });

  it('forgets what was chosen below a changed choice', () => {
    const deep = openTopic(pickLevel(pickSubject(pickVersion('v1'), 's1'), 'l1'), topic('t1'));
    expect(pickLevel(deep, 'l2')).toMatchObject({ levelId: 'l2', trail: [] });
    expect(pickSubject(deep, 's2')).toMatchObject({ subjectId: 's2', levelId: null, trail: [] });
    expect(pickVersion('v2')).toEqual({ versionId: 'v2', subjectId: null, levelId: null, trail: [] });
  });

  it('opens topics as a trail and asks for the children of the last one', () => {
    let state = pickLevel(pickSubject(pickVersion('v1'), 's1'), 'l1');
    expect(parentTopicId(state)).toBeUndefined();
    expect(currentTopic(state)).toBeNull();
    state = openTopic(state, topic('a'));
    state = openTopic(state, topic('b'));
    expect(state.trail.map((item) => item.id)).toEqual(['a', 'b']);
    expect(parentTopicId(state)).toBe('b');
  });
});

describe('going back', () => {
  it('undoes the last choice, one at a time, down to the start', () => {
    let state = openTopic(pickLevel(pickSubject(pickVersion('v1'), 's1'), 'l1'), topic('a'));
    state = stepBack(state);
    expect(state.trail).toEqual([]);
    expect(state.levelId).toBe('l1');
    state = stepBack(state);
    expect(state.levelId).toBeNull();
    expect(state.subjectId).toBe('s1');
    state = stepBack(state);
    expect(state.subjectId).toBeNull();
    expect(state.versionId).toBe('v1');
    expect(stepBack(state)).toEqual(BROWSE_START);
    expect(stepBack(BROWSE_START)).toEqual(BROWSE_START);
  });

  it('offers back from the subject list only when the person chose the version', () => {
    const atSubjects = pickVersion('v1');
    expect(canStepBack(atSubjects, false)).toBe(true);
    expect(canStepBack(atSubjects, true)).toBe(false);
    expect(canStepBack(pickSubject(atSubjects, 's1'), true)).toBe(true);
    expect(canStepBack(BROWSE_START, false)).toBe(false);
  });
});

describe('the versions', () => {
  it('offers only the ones in force today, in the API order', () => {
    const list = [version('1', false), version('2', true), version('3', true)];
    expect(usableVersions(list).map((item) => item.id)).toEqual(['2', '3']);
    expect(soleVersion(list)).toBeNull();
  });

  it('chooses for the person when exactly one is in force', () => {
    expect(soleVersion([version('1', false), version('2', true)])?.id).toBe('2');
    expect(soleVersion([])).toBeNull();
    expect(soleVersion([version('1', false)])).toBeNull();
  });
});

describe('what a topic offers', () => {
  it('opens when it has sub-topics or objectives and says which', () => {
    expect(topicHint(topic('a', { hasChildren: true, objectiveCount: 3 }))).toBe('both');
    expect(topicHint(topic('a', { hasChildren: true }))).toBe('topics');
    expect(topicHint(topic('a', { objectiveCount: 2 }))).toBe('objectives');
    expect(topicHint(topic('a'))).toBe('none');
    expect(isOpenable(topic('a', { hasChildren: true }))).toBe(true);
    expect(isOpenable(topic('a'))).toBe(false);
  });

  it('lists objectives only for an opened topic that has some of its own', () => {
    expect(listsObjectives(null)).toBe(false);
    expect(listsObjectives(topic('a', { hasChildren: true }))).toBe(false);
    expect(listsObjectives(topic('a', { objectiveCount: 1 }))).toBe(true);
  });
});

describe('the words of the trail', () => {
  const subjects = [{ id: 's1', code: 'MATH', name: { en: 'Mathematics', am: 'ሂሳብ' } }] as BrowseSubject[];
  const levels = [{ id: 'l1', code: 'G5', name: { en: 'Grade 5' }, sequence: 5 }] as BrowseLevel[];
  const versions = [version('1', true)];
  const state = openTopic(pickLevel(pickSubject(pickVersion('1'), 's1'), 'l1'), topic('a'));

  it('names subject, grade and topics in the viewer language, English as the fallback', () => {
    expect(crumbs(state, { versions, subjects, levels }, 'am', { showVersion: false })).toEqual(['ሂሳብ', 'Grade 5', 'ርዕስ a']);
    expect(crumbs(state, { versions, subjects, levels }, 'en', { showVersion: false })).toEqual(['Mathematics', 'Grade 5', 'Topic a']);
  });

  it('adds the curriculum only when the person had to choose it', () => {
    expect(crumbs(state, { versions, subjects, levels }, 'en', { showVersion: true })[0]).toBe('Curriculum 1');
  });

  it('is empty at the start and while lists are still loading', () => {
    expect(crumbs(BROWSE_START, {}, 'en', { showVersion: true })).toEqual([]);
    expect(crumbs(pickSubject(pickVersion('1'), 's1'), {}, 'en', { showVersion: false })).toEqual([]);
  });
});
