import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join } from 'node:path';

import { describe, expect, it } from 'vitest';

import { messages } from '@school/i18n';

import { LESSON_STATUSES, statusLook } from './lessons';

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

function leaves(tree: Tree, prefix: string): string[] {
  return Object.entries(tree).flatMap(([name, value]) => (typeof value === 'string' ? [`${prefix}.${name}`] : leaves(value, `${prefix}.${name}`)));
}

describe('the timetable catalog', () => {
  const used = new Set<string>();
  for (const file of sources(SRC)) {
    for (const match of readFileSync(file, 'utf8').matchAll(/mobile\.timetable\.[A-Za-z0-9_.]*[A-Za-z0-9_]/g)) used.add(match[0]);
  }
  // Keys chosen at run time are written out here.
  for (const status of LESSON_STATUSES) used.add(statusLook(status).labelKey);
  // The type of `StatusLook.labelKey` is a template literal that names the group, not a key.
  used.delete('mobile.timetable.status');

  it('finds the keys of the code', () => {
    expect(used.size).toBeGreaterThan(30);
  });

  for (const locale of ['en', 'am'] as const) {
    it(`has every key the code uses, in ${locale}`, () => {
      const missing = [...used].filter((key) => !has(messages[locale] as unknown as Tree, key));
      expect(missing).toEqual([]);
    });

    it(`has no key the code does not use, in ${locale}`, () => {
      const tree = (messages[locale] as unknown as { mobile: { timetable: Tree } }).mobile.timetable;
      const dead = leaves(tree, 'mobile.timetable').filter((key) => !used.has(key));
      expect(dead).toEqual([]);
    });

    it(`has no plural in ${locale} (Hermes has no Intl.PluralRules)`, () => {
      const tree = (messages[locale] as unknown as { mobile: { timetable: Tree } }).mobile.timetable;
      const offenders = leaves(tree, 'mobile.timetable').filter((key) => {
        let node: string | Tree = tree;
        for (const part of key.split('.').slice(2)) node = (node as Tree)[part] as string | Tree;
        return typeof node === 'string' && /\b(plural|select|selectordinal)\b/.test(node);
      });
      expect(offenders).toEqual([]);
    });
  }
});
