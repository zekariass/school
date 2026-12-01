import { describe, expect, it } from 'vitest';

import { CARD_DEDUPE_MS, ScanDeduper, cardTokenOf, classifyScan } from './scan-input';

const SESSION = '11111111-1111-4111-8111-111111111111';
const CODE = 'abcdefghijklmnopqrstuv'; // 22 characters
const TOKEN = 'Zm9vYmFyYmF6cXV4MTIzNA'; // 22 characters

describe('classifyScan', () => {
  it('reads a rotating code as the session id and the code after the dot', () => {
    expect(classifyScan(`${SESSION}.${CODE}`)).toEqual({ kind: 'rotating', sessionId: SESSION, code: CODE });
    expect(classifyScan(`  ${SESSION.toUpperCase()}.${CODE}\n`)).toEqual({ kind: 'rotating', sessionId: SESSION, code: CODE });
  });

  it('reads a bare token of plausible shape as a card', () => {
    expect(classifyScan(TOKEN)).toEqual({ kind: 'card', token: TOKEN });
    expect(cardTokenOf(TOKEN)).toBe(TOKEN);
  });

  it('is not ours for anything else: other QR codes, urls, a login code, empty, a code with a bad session', () => {
    for (const data of ['', ' ', 'hello', 'https://example.com/x', 'ABCDE-FGHIJ', `x.${CODE}`, `${SESSION}.`, `${SESSION}.short`, 'a'.repeat(65), `${TOKEN}.${CODE}`, 'tok en 22 chars long!!']) {
      expect(classifyScan(data)).toEqual({ kind: 'unknown' });
    }
    expect(cardTokenOf(`${SESSION}.${CODE}`)).toBeNull();
    expect(cardTokenOf('nope')).toBeNull();
  });
});

describe('ScanDeduper (the same card within a few seconds is one scan locally)', () => {
  it('accepts a value once per window, then again after it', () => {
    let now = 1_000;
    const deduper = new ScanDeduper(CARD_DEDUPE_MS, () => now);
    expect(deduper.accept(TOKEN)).toBe(true);
    now += 1_000;
    expect(deduper.accept(TOKEN)).toBe(false);
    now += CARD_DEDUPE_MS - 1_000;
    expect(deduper.accept(TOKEN)).toBe(true);
  });

  it('keeps different cards apart and lets a refused scan be tried again at once', () => {
    const now = 0;
    const deduper = new ScanDeduper(CARD_DEDUPE_MS, () => now);
    expect(deduper.accept('a')).toBe(true);
    expect(deduper.accept('b')).toBe(true);
    expect(deduper.accept('a')).toBe(false);
    deduper.release('a');
    expect(deduper.accept('a')).toBe(true);
    deduper.clear();
    expect(deduper.accept('b')).toBe(true);
  });

  it('never keeps the value itself, only a fingerprint, and forgets that when its window is over', () => {
    let now = 0;
    const deduper = new ScanDeduper(1_000, () => now);
    deduper.accept(TOKEN);
    const seen = () => (deduper as unknown as { seen: Map<string, number> }).seen;
    expect([...seen().keys()].join()).not.toContain(TOKEN);
    expect([...seen().keys()].join()).not.toContain(TOKEN.slice(0, 8));
    now = 5_000;
    deduper.accept('other-value-1234567');
    expect(seen().size).toBe(1);
  });
});
