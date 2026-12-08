import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join } from 'node:path';

import { describe, expect, it } from 'vitest';

import { messages } from '@school/i18n';

type Tree = { [key: string]: string | Tree };

const SRC = join(__dirname, '..', '..');
const ROOTS = [join(SRC, 'lib', 'tutor-directory'), join(SRC, 'components', 'tutor-directory'), join(SRC, 'app', 'tutor-directory')];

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

function leaves(tree: Tree, path: string): string[] {
  return Object.entries(tree).flatMap(([key, value]) => (typeof value === 'string' ? [`${path}${key}`] : leaves(value, `${path}${key}.`)));
}

const used = new Set<string>();
for (const file of ROOTS.flatMap(sources)) {
  for (const match of readFileSync(file, 'utf8').matchAll(/'((?:mobile\.tutorDirectory|tutorDirectory|tutors|common)\.[A-Za-z0-9_.]*[A-Za-z0-9_])'/g)) used.add(match[1]!);
}

describe('the tutor directory catalog', () => {
  it('finds the keys of the code', () => {
    expect(used.size).toBeGreaterThan(60);
  });

  it.each(['en', 'am'] as const)('has every key the code uses, without an ICU plural, in %s', (locale) => {
    expect([...used].filter((key) => typeof node(messages[locale] as Tree, key) !== 'string')).toEqual([]);
    expect([...used].filter((key) => /\{\s*\w+\s*,\s*(plural|selectordinal|select)/.test(node(messages[locale] as Tree, key) as string))).toEqual([]);
  });

  it('has no phone key of its own that the code does not use', () => {
    const own = node(messages.en as Tree, 'mobile.tutorDirectory') as Tree;
    expect(leaves(own, 'mobile.tutorDirectory.').filter((key) => !used.has(key))).toEqual([]);
  });
});
