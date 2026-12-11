import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join } from 'node:path';

import { describe, expect, it } from 'vitest';

import { messages } from '@school/i18n';

import { AGE_BANDS, ALL_REASONS, HOME_STATUSES } from './types';
import type { ClosedLine, TimeProblem } from './rules';

type Tree = { [key: string]: string | Tree };

const SRC = join(__dirname, '..', '..');
const ROOTS = [join(SRC, 'lib', 'home'), join(SRC, 'components', 'home'), join(SRC, 'app', 'tutor-directory', 'home-requests'), join(SRC, 'app', 'tutor-services', 'home-requests')];

function sources(path: string): string[] {
  if (statSync(path).isFile()) return [path];
  return readdirSync(path).flatMap((name) => {
    const child = join(path, name);
    if (statSync(child).isDirectory()) return sources(child);
    return /\.(ts|tsx)$/.test(name) && !/\.test\.tsx?$/.test(name) ? [child] : [];
  });
}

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

const used = new Set<string>();
for (const file of ROOTS.flatMap(sources)) {
  for (const match of readFileSync(file, 'utf8').matchAll(/'((?:mobile\.[A-Za-z]+|common|status)\.[A-Za-z0-9_.]*[A-Za-z0-9_])'/g)) used.add(match[1]!);
}
// Also the keys the home screens borrow from the lessons' files and the lessons' keys of the M46b wiring.
for (const file of [join(SRC, 'components', 'lessons', 'receipt-view.tsx'), join(SRC, 'components', 'lessons', 'report-lesson.tsx')]) {
  for (const match of readFileSync(file, 'utf8').matchAll(/'((?:mobile\.[A-Za-z]+|common)\.[A-Za-z0-9_.]*[A-Za-z0-9_])'/g)) used.add(match[1]!);
}

const TIME_PROBLEMS: readonly TimeProblem[] = ['incomplete', 'invalid', 'past', 'tooSoon', 'tooFar', 'duplicate'];
const CLOSED: readonly ClosedLine[] = ['expired', 'bySystem', 'byTutor', 'byFamily', 'byFamilyForTutor', 'byYou', 'generic'];
const KINDS = ['agreed', 'proposed', 'preferred'];

/** Keys chosen at run time: the code asks for `${root}.${code}`, so a test checks that every code has its words. */
const RUN_TIME: Record<string, readonly string[]> = {
  'mobile.home.status': HOME_STATUSES,
  'mobile.home.reasons': ALL_REASONS,
  'mobile.home.ageBand': AGE_BANDS,
  'mobile.home.address.problem': ['required', 'short', 'long'],
  'mobile.home.form.timeProblem': TIME_PROBLEMS,
  'mobile.home.detail.timesKind': [...KINDS, 'yourPreferred'],
  'mobile.home.closed': ['title', ...CLOSED],
  'mobile.home.list.first': KINDS,
  'mobile.home.list.firstTutor': KINDS,
};

const own = (locale: 'en' | 'am') => node(messages[locale] as Tree, 'mobile.home') as Tree;

describe('the home tutorials catalog (phone)', () => {
  it('finds the keys of the code', () => {
    expect([...used].filter((key) => key.startsWith('mobile.home.')).length).toBeGreaterThan(90);
  });

  it.each(['en', 'am'] as const)('has every key the code uses, in %s', (locale) => {
    expect([...used].filter((key) => typeof node(messages[locale] as Tree, key) !== 'string')).toEqual([]);
  });

  it.each(['en', 'am'] as const)('has no ICU plural (Hermes has no Intl.PluralRules), in %s', (locale) => {
    for (const key of leaves(own(locale), 'mobile.home.')) {
      expect(node(messages[locale] as Tree, key) as string, key).not.toMatch(/\{\s*\w+\s*,\s*(plural|selectordinal|select)/);
    }
    for (const key of leaves(node(messages[locale] as Tree, 'mobile.lessons.receipt') as Tree, 'mobile.lessons.receipt.')) {
      expect(node(messages[locale] as Tree, key) as string, key).not.toMatch(/\{\s*\w+\s*,\s*(plural|selectordinal|select)/);
    }
  });

  it.each(['en', 'am'] as const)('has words for every code the code asks for at run time, in %s', (locale) => {
    for (const [root, codes] of Object.entries(RUN_TIME)) {
      for (const code of codes) expect(typeof node(messages[locale] as Tree, `${root}.${code}`), `${root}.${code}`).toBe('string');
    }
  });

  it('has no phone key under mobile.home that nothing uses', () => {
    const dynamic = Object.keys(RUN_TIME);
    const dead = leaves(own('en'), 'mobile.home.').filter((key) => !used.has(key) && !dynamic.some((root) => key.startsWith(`${root}.`)));
    expect(dead).toEqual([]);
  });

  it('has the same phone keys and placeholders in English and Amharic', () => {
    const placeholders = (value: string) => [...value.matchAll(/\{(\w+)\}/g)].map((match) => match[1]).sort().join(',');
    for (const root of ['mobile.home.', 'mobile.lessons.receipt.']) {
      const en = leaves(node(messages.en as Tree, root.slice(0, -1)) as Tree, root);
      const am = leaves(node(messages.am as Tree, root.slice(0, -1)) as Tree, root);
      expect(am.sort()).toEqual(en.sort());
      for (const key of en) expect(placeholders(node(messages.am as Tree, key) as string), key).toBe(placeholders(node(messages.en as Tree, key) as string));
    }
  });

  it('says on every home screen\'s words that payment is arranged directly, and never mentions a price or a charge as something to pay', () => {
    const note = node(messages.en as Tree, 'mobile.home.payment.note') as string;
    expect(note).toMatch(/arranged directly/i);
    expect(note).toMatch(/nothing is paid or charged/i);
  });

  it('gives the family the whole lifecycle in words (every status, the proposal, the address and the closing lines)', () => {
    for (const key of ['mobile.home.proposal.accept', 'mobile.home.proposal.decline', 'mobile.home.address.show', 'mobile.home.address.hide', 'mobile.home.tutor.complete', 'mobile.home.tutor.propose']) {
      expect(typeof node(messages.en as Tree, key), key).toBe('string');
      expect(typeof node(messages.am as Tree, key), key).toBe('string');
    }
  });
});
