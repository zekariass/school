import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join } from 'node:path';

import { describe, expect, it } from 'vitest';

import { messages } from '@school/i18n';

import { OWN_KEYS, SCAN_KEYS } from './labels';

type Tree = { [key: string]: string | Tree };

const SRC = join(__dirname, '..', '..');

function sources(dir: string): string[] {
  return readdirSync(dir).flatMap((name) => {
    const path = join(dir, name);
    if (statSync(path).isDirectory()) return sources(path);
    return /\.(ts|tsx)$/.test(name) && !/\.test\.ts$/.test(name) ? [path] : [];
  });
}

function has(tree: Tree, key: string): boolean {
  let node: string | Tree | undefined = tree;
  for (const part of key.split('.')) {
    if (typeof node !== 'object' || !(part in node)) return false;
    node = node[part];
  }
  return typeof node === 'string';
}

function leaves(tree: Tree, path = ''): [string, string][] {
  return Object.entries(tree).flatMap(([key, value]) => (typeof value === 'string' ? [[`${path}${key}`, value] as [string, string]] : leaves(value, `${path}${key}.`)));
}

const placeholders = (text: string): string[] => [...text.matchAll(/\{(\w+)/g)].map((match) => match[1]!).sort();

/** Keys the screens build at run time (a template literal over a small closed set), so the scan below cannot see them. */
const RUN_TIME_KEYS = [
  ...['locked', 'methodOff', 'schoolNotActive', 'forbidden'].map((failure) => `mobile.attendanceQr.classCode.failure.${failure}`),
  ...['methodOff', 'schoolNotActive', 'forbidden'].map((failure) => `mobile.attendanceQr.staffCode.failure.${failure}`),
  ...SCAN_KEYS.map((key) => `mobile.attendanceQr.${key}`),
  ...OWN_KEYS.map((key) => `mobile.attendanceQr.${key}`),
];

describe('the QR check-in catalog (mobile.attendanceQr)', () => {
  const used = new Set<string>(RUN_TIME_KEYS);
  for (const file of sources(SRC)) {
    for (const match of readFileSync(file, 'utf8').matchAll(/mobile\.attendanceQr\.[A-Za-z0-9_.]*[A-Za-z0-9_](?![.\w$])/g)) used.add(match[0]);
  }

  it('finds the keys of the code', () => {
    expect(used.size).toBeGreaterThan(100);
    expect([...used].some((key) => key.startsWith('mobile.attendanceQr.display.'))).toBe(true);
    expect([...used].some((key) => key.startsWith('mobile.attendanceQr.checkIn.'))).toBe(true);
  });

  it.each(['en', 'am'] as const)('has every key the code uses, in %s', (locale) => {
    expect([...used].filter((key) => !has(messages[locale] as Tree, key))).toEqual([]);
  });

  it('has the same keys with the same placeholders in en and am', () => {
    const en = new Map(leaves((messages.en.mobile as unknown as { attendanceQr: Tree }).attendanceQr));
    const am = new Map(leaves((messages.am.mobile as unknown as { attendanceQr: Tree }).attendanceQr));
    expect([...am.keys()].sort()).toEqual([...en.keys()].sort());
    for (const [key, text] of en) expect(placeholders(am.get(key)!), key).toEqual(placeholders(text));
  });

  it('has no unused key (the catalog is what the screens say, nothing more)', () => {
    const en = leaves((messages.en.mobile as unknown as { attendanceQr: Tree }).attendanceQr).map(([key]) => `mobile.attendanceQr.${key}`);
    expect(en.filter((key) => !used.has(key))).toEqual([]);
  });

  it('is plural-free (Hermes has no Intl.PluralRules) and has no empty text', () => {
    for (const locale of ['en', 'am'] as const) {
      for (const [key, text] of leaves((messages[locale].mobile as unknown as { attendanceQr: Tree }).attendanceQr)) {
        expect(text, `${locale} ${key}`).not.toMatch(/\{\s*\w+\s*,\s*(plural|select|selectordinal)/);
        expect(text.trim(), `${locale} ${key}`).not.toBe('');
      }
    }
  });

  it('never says more about a failed card scan than the API does', () => {
    // The answer for an unknown, expired, malformed or other-school card is one short sentence, in both languages.
    for (const locale of ['en', 'am'] as const) {
      const scan = (messages[locale].mobile as unknown as { attendanceQr: { scan: Record<string, string> } }).attendanceQr.scan;
      expect(scan.invalid).not.toMatch(/expire|school|unknown|wrong|ጊዜው|ሌላ/i);
    }
  });
});
