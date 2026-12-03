import { describe, expect, it } from 'vitest';

import { describeAnswer } from './describe';
import { cardActions, hasUnsaved } from './model';
import { moveItem } from './move';

describe('the buttons of a card', () => {
  it("come from the card's own flags", () => {
    expect(cardActions({ canStart: false, reviewAvailable: false, resultsPublished: false })).toEqual({ continueAttemptId: null, start: false, review: false, results: false });
    expect(cardActions({ inProgressAttemptId: 'a', canStart: true, reviewAvailable: true, resultsPublished: true })).toEqual({ continueAttemptId: 'a', start: true, review: true, results: true });
  });
});

describe('unsaved answers', () => {
  it('are those not yet taken by the school', () => {
    expect((['pending', 'saving', 'retrying', 'failed'] as const).every(hasUnsaved)).toBe(true);
    expect((['idle', 'saved', 'closed'] as const).some(hasUnsaved)).toBe(false);
  });
});

describe('ordering', () => {
  it('moves one place and stays put at the ends', () => {
    expect(moveItem(['a', 'b', 'c'], 1, -1)).toEqual(['b', 'a', 'c']);
    expect(moveItem(['a', 'b', 'c'], 0, -1)).toEqual(['a', 'b', 'c']);
    expect(moveItem(['a', 'b', 'c'], 2, 1)).toEqual(['a', 'b', 'c']);
  });
});

describe('an answer in words', () => {
  const options = [
    { id: 'a', text: 'Apple' },
    { id: 'b', text: 'Banana' },
  ];
  const targets = [{ id: 't', text: 'Tree' }];
  it('names what it is given and judges nothing', () => {
    expect(describeAnswer('SINGLE_CHOICE', options, [], { optionId: 'b' })).toEqual({ kind: 'text', text: 'Banana' });
    expect(describeAnswer('MULTI_CHOICE', options, [], { optionIds: ['a', 'b'] })).toEqual({ kind: 'list', items: ['Apple', 'Banana'], ordered: false });
    expect(describeAnswer('TRUE_FALSE', [], [], { value: false })).toEqual({ kind: 'bool', value: false });
    expect(describeAnswer('NUMERIC', [], [], { number: 0 })).toEqual({ kind: 'text', text: '0' });
    expect(describeAnswer('MATCHING', options, targets, { pairs: [{ leftId: 'a', rightId: 't' }] })).toEqual({ kind: 'pairs', pairs: [['Apple', 'Tree']] });
    expect(describeAnswer('ORDERING', options, [], { order: ['b', 'a'] })).toEqual({ kind: 'list', items: ['Banana', 'Apple'], ordered: true });
    expect(describeAnswer('ESSAY', [], [], undefined)).toEqual({ kind: 'none' });
  });
});
