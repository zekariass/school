import { describe, expect, it } from 'vitest';

import { messages } from '@school/i18n';

import { DECLINE_LABEL, DOCUMENT_TYPE_LABEL, PURPOSES, PURPOSE_LABEL, REQUEST_STATUS_LABEL, chooseChild, documentHeading, hasOpenRequest } from './model';

describe('documentHeading', () => {
  it('names the period and the class when the API sent them, in that order', () => {
    expect(documentHeading({ periodName: 'Term 1', className: '5A' })).toEqual(['Term 1', '5A']);
  });
  it('leaves out what was not sent (a transcript has neither) and never fills it in', () => {
    expect(documentHeading({})).toEqual([]);
    expect(documentHeading({ className: '5A' })).toEqual(['5A']);
    expect(documentHeading({ periodName: '', className: '5A' })).toEqual(['5A']);
  });
});

describe('hasOpenRequest', () => {
  it('is true only while the API lists an OPEN request', () => {
    expect(hasOpenRequest([{ status: 'DECLINED' }, { status: 'OPEN' }])).toBe(true);
    expect(hasOpenRequest([{ status: 'FULFILLED' }, { status: 'DECLINED' }])).toBe(false);
    expect(hasOpenRequest([])).toBe(false);
    expect(hasOpenRequest(undefined)).toBe(false);
  });
});

describe('chooseChild', () => {
  const kids = [
    { studentId: 'a', schools: [{ schoolId: 's1' }] },
    { studentId: 'b', schools: [{ schoolId: 's2' }] },
  ];
  it('opens the child that was asked for, and nothing else when that child is not in the list', () => {
    expect(chooseChild(kids, 'b', null)?.studentId).toBe('b');
    expect(chooseChild(kids, 'zzz', 's1')).toBeNull();
  });
  it('lets a notification that names only the school open the first child of that school, else the first child', () => {
    expect(chooseChild(kids, null, 's2')?.studentId).toBe('b');
    expect(chooseChild(kids, undefined, 'other')?.studentId).toBe('a');
    expect(chooseChild([], null, 's1')).toBeNull();
  });
});

describe('the labels', () => {
  const tree = messages.en as unknown as Record<string, unknown>;
  const find = (key: string): unknown => key.split('.').reduce<unknown>((node, part) => (node as Record<string, unknown> | undefined)?.[part], tree);
  it('are catalog keys that exist, one per enum value of the API', () => {
    const all = [...Object.values(DOCUMENT_TYPE_LABEL), ...Object.values(PURPOSE_LABEL), ...Object.values(REQUEST_STATUS_LABEL), ...Object.values(DECLINE_LABEL)];
    expect(all.filter((key) => typeof find(key) !== 'string')).toEqual([]);
    expect(Object.keys(PURPOSE_LABEL).sort()).toEqual([...PURPOSES].sort());
  });
});
