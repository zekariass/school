import { describe, expect, it } from 'vitest';

import { MAX_FILES, emptyHandIn, fileCount, handInFromDraft, handInProblems, handInReducer, isDirty, type HandInState } from './handin';
import type { PhotoDraft } from './outbox';
import type { AssignmentFile } from './types';

const photo = (key: string): PhotoDraft => ({ key, uri: `file:///cache/${key}.jpg`, fileName: `${key}.jpg`, sizeBytes: 100 });
const file = (mediaId: string): AssignmentFile => ({ mediaId, kind: 'IMAGE', mimeType: 'image/jpeg', variants: ['THUMB'] }) as AssignmentFile;

describe('the hand-in form', () => {
  it('collects words and pictures', () => {
    let state = emptyHandIn();
    state = handInReducer(state, { type: 'text', value: 'My answer' });
    state = handInReducer(state, { type: 'addPhoto', photo: photo('a') });
    state = handInReducer(state, { type: 'addPhoto', photo: photo('b') });
    expect(state.text).toBe('My answer');
    expect(state.photos.map((p) => p.key)).toEqual(['a', 'b']);
    state = handInReducer(state, { type: 'removePhoto', key: 'a' });
    expect(state.photos.map((p) => p.key)).toEqual(['b']);
  });

  it('adds a picture once and never beyond the limit (kept files count)', () => {
    let state: HandInState = { ...emptyHandIn(), kept: [file('k1')] };
    state = handInReducer(state, { type: 'addPhoto', photo: photo('a') });
    expect(handInReducer(state, { type: 'addPhoto', photo: photo('a') })).toBe(state);
    for (let i = 0; i < MAX_FILES + 3; i++) state = handInReducer(state, { type: 'addPhoto', photo: photo(`p${i}`) });
    expect(fileCount(state)).toBe(MAX_FILES);
  });

  it('removes a kept file and ignores unknown ones', () => {
    const state = handInFromDraft({ textContent: 'draft words', files: [file('k1'), file('k2')] });
    expect(state.text).toBe('draft words');
    const next = handInReducer(state, { type: 'removeKept', mediaId: 'k1' });
    expect(next.kept.map((f) => f.mediaId)).toEqual(['k2']);
    expect(handInReducer(next, { type: 'removeKept', mediaId: 'zz' })).toBe(next);
    expect(handInReducer(next, { type: 'removePhoto', key: 'zz' })).toBe(next);
  });

  it('starts again from a state (changing a hand-in that failed)', () => {
    const state = { text: 'x', photos: [photo('a')], kept: [] };
    expect(handInReducer(emptyHandIn(), { type: 'reset', state })).toBe(state);
  });
});

describe('what is wrong before it is sent (the API checks again)', () => {
  it('is empty without words or pictures', () => {
    expect(handInProblems(['TEXT', 'PHOTO'], emptyHandIn())).toEqual(['empty']);
    expect(handInProblems(['TEXT', 'PHOTO'], { ...emptyHandIn(), text: '   ' })).toEqual(['empty']);
    expect(handInProblems(['TEXT', 'PHOTO'], { ...emptyHandIn(), text: 'ok' })).toEqual([]);
    expect(handInProblems(['TEXT', 'PHOTO'], { ...emptyHandIn(), photos: [photo('a')] })).toEqual([]);
  });
  it('refuses what the assignment does not ask for', () => {
    expect(handInProblems(['PHOTO'], { ...emptyHandIn(), text: 'words' })).toContain('textNotAccepted');
    expect(handInProblems(['TEXT'], { ...emptyHandIn(), text: 'words', photos: [photo('a')] })).toContain('photosNotAccepted');
  });
  it('counts characters, not code units, against the limit', () => {
    expect(handInProblems(['TEXT'], { ...emptyHandIn(), text: '😀'.repeat(20_000) })).toEqual([]);
    expect(handInProblems(['TEXT'], { ...emptyHandIn(), text: 'a'.repeat(20_001) })).toEqual(['textTooLong']);
  });
});

describe('leaving the form', () => {
  it('asks only when something changed', () => {
    const opened = emptyHandIn();
    expect(isDirty(opened, opened)).toBe(false);
    expect(isDirty(opened, { ...opened, text: '  ' })).toBe(false);
    expect(isDirty(opened, { ...opened, text: 'words' })).toBe(true);
    expect(isDirty(opened, { ...opened, photos: [photo('a')] })).toBe(true);
    const draft = handInFromDraft({ textContent: 'a', files: [file('k1')] });
    expect(isDirty(draft, { ...draft, kept: [] })).toBe(true);
  });
});
