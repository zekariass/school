import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join } from 'node:path';

import { describe, expect, it } from 'vitest';

import { messages } from '@school/i18n';

type Tree = { [key: string]: string | Tree };

const SRC = join(__dirname, '..', '..');
const ROOTS = [join(SRC, 'lib', 'grading'), join(SRC, 'components', 'grading'), join(SRC, 'app', 'grading')];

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

function leaves(tree: Tree, path = ''): [string, string][] {
  return Object.entries(tree).flatMap(([key, value]) => (typeof value === 'string' ? [[`${path}${key}`, value] as [string, string]] : leaves(value, `${path}${key}.`)));
}

/**
 * The catalogs the grading screens read (their own `mobile.grading.*` and what they share with the web), in the grading folders
 * and in the two entry points outside them: the guardian's child page and the class page.
 */
const files = [...ROOTS.flatMap(sources), join(SRC, 'app', 'child', '[studentId].tsx'), join(SRC, 'app', 'class', '[classId]', 'index.tsx')];
const used = new Set<string>();
for (const file of files) {
  for (const match of readFileSync(file, 'utf8').matchAll(/'((?:mobile\.grading|family\.grading|school\.grading|common)\.[A-Za-z0-9_.]*[A-Za-z0-9_])'/g)) used.add(match[1]!);
}

const own = (locale: 'en' | 'am') => node(messages[locale] as Tree, 'mobile.grading') as Tree;
const placeholders = (text: string) => [...text.matchAll(/\{(\w+)\}/g)].map((match) => match[1]).sort();

describe('the grading catalog', () => {
  it('finds the keys of the code', () => {
    expect(used.size).toBeGreaterThan(30);
  });

  it.each(['en', 'am'] as const)('has every key the code uses, in %s', (locale) => {
    expect([...used].filter((key) => typeof node(messages[locale] as Tree, key) !== 'string')).toEqual([]);
  });

  it('has no key of its own that the code does not use', () => {
    expect(leaves(own('en'), 'mobile.grading.').map(([key]) => key).filter((key) => !used.has(key))).toEqual([]);
  });

  it('has the same keys and placeholders in en and am', () => {
    const en = new Map(leaves(own('en')));
    const am = new Map(leaves(own('am')));
    expect([...am.keys()].sort()).toEqual([...en.keys()].sort());
    for (const [key, text] of en) expect(placeholders(am.get(key)!), key).toEqual(placeholders(text));
  });

  it.each(['en', 'am'] as const)('has no ICU plural or select in anything it shows (%s): Hermes has no Intl.PluralRules', (locale) => {
    const offenders = [...used].filter((key) => /\{\s*\w+\s*,\s*(plural|selectordinal|select)/.test(node(messages[locale] as Tree, key) as string));
    expect(offenders).toEqual([]);
  });
});
