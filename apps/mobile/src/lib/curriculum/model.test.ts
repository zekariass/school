import { describe, expect, it } from 'vitest';

import {
  BASIS_NOTE_MAX,
  MASTERY_LEVELS,
  canOfferMastery,
  chooseChild,
  classOffersProgress,
  cleanNote,
  filledSteps,
  hasBasisNote,
  isEvidenceSource,
  isMasteryLevel,
  levelCounts,
  mergePages,
  objectiveLine,
  offersStudent,
  pickText,
  recordProblem,
  scorePercent,
  searchTerm,
} from './model';

describe('levels', () => {
  it('has five levels, lowest first, and fills as many steps as the level reached', () => {
    expect(MASTERY_LEVELS).toHaveLength(5);
    expect(MASTERY_LEVELS.map(filledSteps)).toEqual([0, 1, 2, 3, 4]);
  });
  it('draws nothing for a level it does not know', () => {
    expect(filledSteps('SOMETHING_NEW')).toBe(0);
    expect(isMasteryLevel('SOMETHING_NEW')).toBe(false);
    expect(isMasteryLevel('MASTERED')).toBe(true);
  });
  it('counts what is listed at each level and ignores unknown ones', () => {
    const counts = levelCounts([{ level: 'MASTERED' }, { level: 'MASTERED' }, { level: 'EMERGING' }, { level: 'X' }]);
    expect(counts).toEqual({ NOT_STARTED: 0, EMERGING: 1, DEVELOPING: 0, PROFICIENT: 0, MASTERED: 2 });
  });
  it('knows the evidence sources', () => {
    expect(isEvidenceSource('QUIZ_ATTEMPT')).toBe(true);
    expect(isEvidenceSource('OTHER')).toBe(false);
  });
});

describe('scorePercent', () => {
  it('is a whole percentage of 0 to 1 and absent without a score', () => {
    expect(scorePercent(0.756)).toBe(76);
    expect(scorePercent(0)).toBe(0);
    expect(scorePercent(1.4)).toBe(100);
    expect(scorePercent(undefined)).toBeNull();
    expect(scorePercent(Number.NaN)).toBeNull();
  });
});

describe('mergePages', () => {
  it('keeps the API order and drops a row repeated after paging', () => {
    const merged = mergePages([{ items: [{ id: 'a' }, { id: 'b' }] }, { items: [{ id: 'b' }, { id: 'c' }] }]);
    expect(merged.map((row) => row.id)).toEqual(['a', 'b', 'c']);
    expect(mergePages(undefined)).toEqual([]);
  });
});

describe('texts', () => {
  const map = { en: 'Add fractions', am: 'ክፍልፋይ መደመር' };
  it('prefers the viewer language, then English, then whatever the API sent', () => {
    expect(pickText(map, 'am')).toBe('ክፍልፋይ መደመር');
    expect(pickText(map, 'am-ET')).toBe('ክፍልፋይ መደመር');
    expect(pickText(map, 'fr')).toBe('Add fractions');
    expect(pickText({ om: 'x' }, 'fr')).toBe('x');
    expect(pickText(undefined, 'en')).toBe('');
  });
  it('gives the code and the text of an objective', () => {
    expect(objectiveLine({ code: 'M.3.1', description: map }, 'en')).toEqual({ code: 'M.3.1', text: 'Add fractions' });
    expect(objectiveLine({ description: map }, 'en').code).toBe('');
  });
});

describe('the basis note', () => {
  it('is shown only when the API sent one', () => {
    expect(hasBasisNote({})).toBe(false);
    expect(hasBasisNote({ basisNote: '   ' })).toBe(false);
    expect(hasBasisNote({ basisNote: 'Showed it in class' })).toBe(true);
  });
  it('is trimmed for a request and left out when empty', () => {
    expect(cleanNote('  hi  ')).toBe('hi');
    expect(cleanNote('   ')).toBeUndefined();
  });
});

describe('who is offered what', () => {
  it('offers the class tile to the teacher of an active class in a school where the curriculum is on for them', () => {
    const cls = { role: 'TEACHER', status: 'ACTIVE' };
    expect(classOffersProgress(cls, { enabled: true, canBrowse: true })).toBe(true);
    expect(classOffersProgress(cls, { enabled: false, canBrowse: false })).toBe(false);
    expect(classOffersProgress(cls, { enabled: true, canBrowse: false })).toBe(false);
    expect(classOffersProgress(cls, undefined)).toBe(false);
    expect(classOffersProgress({ role: 'STUDENT', status: 'ACTIVE' }, { enabled: true, canBrowse: true })).toBe(false);
    expect(classOffersProgress({ role: 'TEACHER', status: 'ARCHIVED' }, { enabled: true, canBrowse: true })).toBe(false);
    expect(classOffersProgress(undefined, { enabled: true, canBrowse: true })).toBe(false);
  });
  it('offers recording only for a class the API lists with a subject the person may decide for', () => {
    const caps = { canRecordMastery: true, masteryScopes: [{ classId: 'c1', subjectIds: ['math'] }, { classId: 'c2', subjectIds: [] }] };
    expect(canOfferMastery(caps, 'c1')).toBe(true);
    // another class, a class with no subject, an unknown class
    expect(canOfferMastery(caps, 'c3')).toBe(false);
    expect(canOfferMastery(caps, 'c2')).toBe(false);
    expect(canOfferMastery(caps, undefined)).toBe(false);
    // the flag decides first: a person the API says may not record is offered nothing
    expect(canOfferMastery({ canRecordMastery: false, masteryScopes: caps.masteryScopes }, 'c1')).toBe(false);
    expect(canOfferMastery({ canRecordMastery: true, masteryScopes: [] }, 'c1')).toBe(false);
    // nothing is offered before the answer is there
    expect(canOfferMastery(undefined, 'c1')).toBe(false);
  });
  it('offers a student the entry only when the school says the curriculum is on', () => {
    expect(offersStudent({ enabled: true })).toBe(true);
    expect(offersStudent({ enabled: false })).toBe(false);
    expect(offersStudent(undefined)).toBe(false);
  });
  it('opens a guardian on the child asked for, else the first', () => {
    const kids = [
      { studentId: 'a', schools: [] },
      { studentId: 'b', schools: [] },
    ];
    expect(chooseChild(kids, 'b')?.studentId).toBe('b');
    expect(chooseChild(kids, null)?.studentId).toBe('a');
    expect(chooseChild(kids, 'zzz')).toBeNull();
    expect(chooseChild([], undefined)).toBeNull();
  });
});

describe('recording a level', () => {
  it('searches only for text of the length the API accepts', () => {
    expect(searchTerm('f')).toBeNull();
    expect(searchTerm('  f ')).toBeNull();
    expect(searchTerm(' fr ')).toBe('fr');
    expect(searchTerm('x'.repeat(101))).toBeNull();
    expect(searchTerm('x'.repeat(100))).toHaveLength(100);
  });
  it('names the first thing missing', () => {
    expect(recordProblem({ objectiveId: null, level: null, note: '' })).toBe('objective');
    expect(recordProblem({ objectiveId: 'o', level: null, note: '' })).toBe('level');
    expect(recordProblem({ objectiveId: 'o', level: 'NOPE', note: '' })).toBe('level');
    expect(recordProblem({ objectiveId: 'o', level: 'MASTERED', note: 'x'.repeat(BASIS_NOTE_MAX + 1) })).toBe('note');
    expect(recordProblem({ objectiveId: 'o', level: 'MASTERED', note: 'x'.repeat(BASIS_NOTE_MAX) })).toBeNull();
  });
});
