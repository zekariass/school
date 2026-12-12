import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join } from 'node:path';

import { describe, expect, it } from 'vitest';

import { messages } from '@school/i18n';

import { knownAgeBand } from '@/lib/lessons/rules';
import { INTRO_LABEL } from '@/lib/moderation/reasons';

type Tree = { [key: string]: string | Tree };

const SRC = join(__dirname, '..', '..');
const ROOTS = [
  join(SRC, 'lib', 'reviews'),
  join(SRC, 'components', 'reviews'),
  join(SRC, 'app', 'tutor-services', 'reviews.tsx'),
  join(SRC, 'components', 'lessons', 'tutor-area-tabs.tsx'),
];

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

/** Every catalog key written as a plain string in the review code. */
const used = new Set<string>();
for (const file of ROOTS.flatMap(sources)) {
  for (const match of readFileSync(file, 'utf8').matchAll(/'((?:mobile|common|tutorDirectory)\.[A-Za-z0-9_.]*[A-Za-z0-9_])'/g)) used.add(match[1]!);
}

/** Keys chosen at run time: the age band words the author line uses (`mobile.lessons.tutor.ageBand.${band}`). */
const AGE_BANDS = ['UNDER_6', 'AGE_6_TO_9', 'AGE_10_TO_12', 'AGE_13_TO_15', 'AGE_16_TO_17', 'MINOR', 'ADULT'] as const;
/** The run-time keys the review code builds, by prefix: the root is never listed as a plain key. */
const RUN_TIME_PREFIXES = ['mobile.lessons.tutor.ageBand'];
for (const key of [...used]) if (RUN_TIME_PREFIXES.includes(key)) used.delete(key);

const own = (locale: 'en' | 'am') => node(messages[locale] as Tree, 'mobile.reviews') as Tree;

describe('the reviews catalog (phone)', () => {
  it('finds the keys of the code', () => {
    expect(used.size).toBeGreaterThan(50);
  });

  it.each(['en', 'am'] as const)('has every key the code uses, without an ICU plural (Hermes has no Intl.PluralRules), in %s', (locale) => {
    expect([...used].filter((key) => typeof node(messages[locale] as Tree, key) !== 'string')).toEqual([]);
    for (const key of leaves(own(locale), 'mobile.reviews.')) {
      expect(node(messages[locale] as Tree, key) as string, key).not.toMatch(/\{\s*\w+\s*,\s*(plural|selectordinal|select)/);
    }
  });

  it.each(['en', 'am'] as const)('has the age band words and the tab in %s', (locale) => {
    for (const band of AGE_BANDS) expect(typeof node(messages[locale] as Tree, `mobile.lessons.tutor.ageBand.${band}`), band).toBe('string');
    expect(typeof node(messages[locale] as Tree, 'mobile.lessons.tutor.tabs.reviews')).toBe('string');
    expect(typeof node(messages[locale] as Tree, INTRO_LABEL.TUTOR_REVIEW)).toBe('string');
  });

  it('knows every age band the words exist for', () => {
    for (const band of AGE_BANDS) expect(knownAgeBand(band)).toBe(band);
  });

  it('has no review key that nothing uses', () => {
    const dead = leaves(own('en'), 'mobile.reviews.').filter((key) => !used.has(key));
    expect(dead).toEqual([]);
  });

  it('has the same keys and placeholders in English and Amharic', () => {
    const placeholders = (value: string) => [...value.matchAll(/\{(\w+)\}/g)].map((match) => match[1]).sort().join(',');
    const en = leaves(own('en'), 'mobile.reviews.');
    const am = leaves(own('am'), 'mobile.reviews.');
    expect(am.sort()).toEqual(en.sort());
    for (const key of en) expect(placeholders(node(messages.am as Tree, key) as string), key).toBe(placeholders(node(messages.en as Tree, key) as string));
  });

  it('says in English what the privacy of a review promises', () => {
    const en = messages.en as Tree;
    expect(node(en, 'mobile.reviews.rate.body')).toMatch(/never your name/i);
    expect(node(en, 'mobile.reviews.tutor.notShown')).toMatch(/at least \{min\} different families/);
    expect(node(en, 'mobile.reviews.tutor.replyBody')).toMatch(/once/i);
    expect(node(en, 'mobile.reviews.own.rateBody')).toMatch(/once/i);
  });
});
