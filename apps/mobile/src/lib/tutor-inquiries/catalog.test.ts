import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join } from 'node:path';

import { describe, expect, it } from 'vitest';

import { messages } from '@school/i18n';

type Tree = { [key: string]: string | Tree };

const SRC = join(__dirname, '..', '..');
const ROOTS = [join(SRC, 'lib', 'tutor-inquiries'), join(SRC, 'components', 'tutor-inquiries'), join(SRC, 'app', 'tutor-inquiries')];

function sources(dir: string): string[] {
  return readdirSync(dir).flatMap((name) => {
    const path = join(dir, name);
    if (statSync(path).isDirectory()) return sources(path);
    return /\.(ts|tsx)$/.test(name) && !/\.test\.tsx?$/.test(name) ? [path] : [];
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

function leaves(tree: Tree, path: string): [string, string][] {
  return Object.entries(tree).flatMap(([key, value]) => (typeof value === 'string' ? [[`${path}${key}`, value] as [string, string]] : leaves(value, `${path}${key}.`)));
}

const used = new Set<string>();
for (const file of ROOTS.flatMap(sources)) {
  for (const match of readFileSync(file, 'utf8').matchAll(/'((?:mobile\.tutorInquiries|mobile\.moderation|tutorDirectory|common)\.[A-Za-z0-9_.]*[A-Za-z0-9_])'/g)) used.add(match[1]!);
}
// keys chosen at run time (by enum value): the label maps list them all
for (const role of ['PARENT', 'LEARNER']) used.add(`mobile.tutorInquiries.role.${role}`);

const own = (locale: 'en' | 'am') => node(messages[locale] as Tree, 'mobile.tutorInquiries') as Tree;

describe('the tutor inquiry catalog', () => {
  it('finds the keys of the code', () => {
    expect(used.size).toBeGreaterThan(60);
  });

  it.each(['en', 'am'] as const)('has every key the code uses in %s', (locale) => {
    expect([...used].filter((key) => typeof node(messages[locale] as Tree, key) !== 'string')).toEqual([]);
  });

  it.each(['en', 'am'] as const)('has no ICU plural or select in %s (Hermes has no Intl.PluralRules)', (locale) => {
    expect(leaves(own(locale), 'mobile.tutorInquiries.').filter(([, text]) => /\{\s*\w+\s*,\s*(plural|selectordinal|select)/.test(text))).toEqual([]);
  });

  it('has the same keys and placeholders in en and am', () => {
    const en = new Map(leaves(own('en'), ''));
    const am = new Map(leaves(own('am'), ''));
    expect([...am.keys()].sort()).toEqual([...en.keys()].sort());
    const placeholders = (text: string) => [...text.matchAll(/\{(\w+)\}/g)].map((match) => match[1]).sort();
    for (const [key, text] of en) expect(placeholders(am.get(key)!), key).toEqual(placeholders(text));
  });

  it('has no key of its own that the code does not use', () => {
    expect(leaves(own('en'), 'mobile.tutorInquiries.').filter(([key]) => !used.has(key)).map(([key]) => key)).toEqual([]);
  });

  it('writes no safety promise of its own: the notices, the refusals and the outcomes are the API\'s words', () => {
    for (const [key, text] of leaves(own('en'), '')) {
      expect(text, key).not.toMatch(/police|helpline|hotline|safe\b|guarantee|\bverified\b|will (be )?(look|review|investigat|punish|remov)/i);
    }
  });
});
