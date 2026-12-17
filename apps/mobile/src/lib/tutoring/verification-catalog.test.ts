import { readFileSync } from 'node:fs';
import { join } from 'node:path';

import { describe, expect, it } from 'vitest';

import { messages } from '@school/i18n';

type Tree = { [key: string]: string | Tree };

const SRC = join(__dirname, '..', '..');
const ROOT = 'mobile.tutorVerification';
const source = readFileSync(join(SRC, 'components', 'tutor-services', 'verification-view.tsx'), 'utf8');
const screen = readFileSync(join(SRC, 'app', 'tutor-services', 'verification.tsx'), 'utf8');

function node(tree: Tree, key: string): string | Tree | undefined {
  let current: string | Tree | undefined = tree;
  for (const part of key.split('.')) {
    if (typeof current !== 'object' || !(part in current)) return undefined;
    current = current[part];
  }
  return current;
}

function leaves(tree: Tree, path: string): string[] {
  return Object.entries(tree).flatMap(([key, value]) => (typeof value === 'string' ? [`${path}${key}`] : leaves(value, `${path}${key}.`)));
}

/** Keys chosen at run time: the stage, the reason code and the state of a document. */
const DYNAMIC = [
  ...['collecting', 'waiting', 'needsInfo', 'verified', 'rejected', 'suspended'].map((stage) => `${ROOT}.stage.${stage}`),
  ...['INCOMPLETE', 'UNREADABLE', 'MISMATCH', 'EXPIRED', 'NOT_ACCEPTED', 'NOT_ELIGIBLE', 'OTHER'].map((code) => `${ROOT}.reason.${code}`),
  ...['missing', 'pending', 'accepted', 'expired', 'rejected'].map((state) => `${ROOT}.document.${state}`),
];

const used = new Set<string>(DYNAMIC);
for (const text of [source, screen]) for (const match of text.matchAll(/'(mobile\.tutorVerification\.[A-Za-z0-9_.]*[A-Za-z0-9_])'/g)) used.add(match[1]!);

describe('the verification screen catalog (phone)', () => {
  it('finds the keys of the code', () => {
    expect(used.size).toBeGreaterThan(25);
  });

  it.each(['en', 'am'] as const)('has every key the code uses, without an ICU plural (Hermes has no Intl.PluralRules), in %s', (locale) => {
    expect([...used].filter((key) => typeof node(messages[locale] as Tree, key) !== 'string')).toEqual([]);
    expect([...used].filter((key) => /\{\s*\w+\s*,\s*(plural|selectordinal|select)/.test(node(messages[locale] as Tree, key) as string))).toEqual([]);
  });

  it('has no key that the code does not use', () => {
    expect(leaves(node(messages.en as Tree, ROOT) as Tree, `${ROOT}.`).filter((key) => !used.has(key))).toEqual([]);
  });

  it('has the same keys and placeholders in English and Amharic', () => {
    const placeholders = (value: string) => [...value.matchAll(/\{(\w+)\}/g)].map((match) => match[1]).sort().join(',');
    const en = leaves(node(messages.en as Tree, ROOT) as Tree, `${ROOT}.`);
    const am = leaves(node(messages.am as Tree, ROOT) as Tree, `${ROOT}.`);
    expect(am.sort()).toEqual(en.sort());
    for (const key of en) expect(placeholders(node(messages.am as Tree, key) as string)).toBe(placeholders(node(messages.en as Tree, key) as string));
  });
});
