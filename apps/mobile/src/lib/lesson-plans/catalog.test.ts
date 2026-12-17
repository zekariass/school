import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join } from 'node:path';

import { describe, expect, it } from 'vitest';

import { messages } from '@school/i18n';

import { DECISION_LABEL, EMPTY_LABEL, LEVEL_LABEL, NEW_PLAN_PROBLEM_LABEL, SCOPE_LABEL, STATUS_LABEL } from './labels';

type Tree = { [key: string]: string | Tree };

const SRC = join(__dirname, '..', '..');

function sources(dir: string): string[] {
  return readdirSync(dir).flatMap((name) => {
    const path = join(dir, name);
    if (statSync(path).isDirectory()) return sources(path);
    return /\.(ts|tsx)$/.test(name) && !/\.test\.tsx?$/.test(name) ? [path] : [];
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

describe('the lesson-plan catalog', () => {
  const used = new Set<string>();
  for (const file of sources(SRC)) {
    for (const match of readFileSync(file, 'utf8').matchAll(/mobile\.lessonPlans\.[A-Za-z0-9_.]*[A-Za-z0-9_]/g)) used.add(match[0]);
  }
  // Keys chosen by an enum value are written out in labels.ts, so they are found above; these are the maps themselves.
  for (const map of [STATUS_LABEL, LEVEL_LABEL, SCOPE_LABEL, DECISION_LABEL, EMPTY_LABEL, NEW_PLAN_PROBLEM_LABEL]) for (const key of Object.values(map)) used.add(key);

  it('finds the keys of the code', () => {
    expect(used.size).toBeGreaterThan(60);
  });

  for (const locale of ['en', 'am'] as const) {
    it(`has every key the code uses, in ${locale}`, () => {
      const missing = [...used].filter((key) => !has(messages[locale] as unknown as Tree, key));
      expect(missing).toEqual([]);
    });

    it(`has no key the code does not use, in ${locale}`, () => {
      const tree = (messages[locale] as unknown as { mobile: { lessonPlans: Tree } }).mobile.lessonPlans;
      const dead = leaves(tree, 'mobile.lessonPlans').filter((key) => !used.has(key));
      expect(dead).toEqual([]);
    });

    it(`has no plural in ${locale} (Hermes has no Intl.PluralRules)`, () => {
      const tree = (messages[locale] as unknown as { mobile: { lessonPlans: Tree } }).mobile.lessonPlans;
      const offenders = leaves(tree, 'mobile.lessonPlans').filter((key) => {
        let node: string | Tree = tree;
        for (const part of key.split('.').slice(2)) node = (node as Tree)[part] as string | Tree;
        return typeof node === 'string' && /\b(plural|select|selectordinal)\b/.test(node);
      });
      expect(offenders).toEqual([]);
    });
  }

  it('has the same keys in English and Amharic', () => {
    const en = leaves((messages.en as unknown as { mobile: { lessonPlans: Tree } }).mobile.lessonPlans, 'x').sort();
    const am = leaves((messages.am as unknown as { mobile: { lessonPlans: Tree } }).mobile.lessonPlans, 'x').sort();
    expect(am).toEqual(en);
  });
});
