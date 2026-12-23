import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join } from 'node:path';

import { describe, expect, it } from 'vitest';

import { messages } from '@school/i18n';

import * as labels from './labels';

type Tree = { [key: string]: string | Tree };

const SRC = join(__dirname, '..', '..');
const ROOTS = [join(SRC, 'lib', 'certificates'), join(SRC, 'components', 'certificates'), join(SRC, 'app', 'certificate')];
const EXTRA = [join(SRC, 'components', 'points', 'badges-section.tsx'), join(SRC, 'app', 'class', '[classId]', 'index.tsx'), join(SRC, 'app', 'class', '_layout.tsx'), join(SRC, 'app', 'class', '[classId]', 'certificates.tsx')];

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

function leaves(tree: Tree, path = ''): [string, string][] {
  return Object.entries(tree).flatMap(([key, value]) => (typeof value === 'string' ? [[`${path}${key}`, value] as [string, string]] : leaves(value, `${path}${key}.`)));
}

describe('the mobile certificates catalog', () => {
  const used = new Set<string>();
  for (const file of [...ROOTS.flatMap(sources), ...EXTRA]) {
    for (const match of readFileSync(file, 'utf8').matchAll(/mobile\.certificates\.[A-Za-z0-9_.]*[A-Za-z0-9_]/g)) used.add(match[0]);
  }
  // Keys chosen by an enum value of the API's template are written out in labels.ts.
  for (const map of Object.values(labels)) for (const key of Object.values(map)) used.add(key);

  it('finds the keys of the code', () => {
    expect(used.size).toBeGreaterThan(30);
  });
  it.each(['en', 'am'] as const)('has every key the code uses, in %s', (locale) => {
    expect([...used].filter((key) => !has(messages[locale] as unknown as Tree, key))).toEqual([]);
  });
  it('has no key the code does not use (a dead message is a translation to review for nothing)', () => {
    const all = leaves((messages.en.mobile as unknown as { certificates: Tree }).certificates, 'mobile.certificates.').map(([key]) => key);
    expect(all.filter((key) => !used.has(key))).toEqual([]);
  });
  it('has the same keys and the same placeholders in en and am', () => {
    const en = new Map(leaves((messages.en.mobile as unknown as { certificates: Tree }).certificates));
    const am = new Map(leaves((messages.am.mobile as unknown as { certificates: Tree }).certificates));
    expect([...am.keys()].sort()).toEqual([...en.keys()].sort());
    const placeholders = (text: string) => [...text.matchAll(/\{(\w+)\}/g)].map((match) => match[1]).sort();
    for (const [key, text] of en) expect(placeholders(am.get(key)!), key).toEqual(placeholders(text));
  });
  it.each(['en', 'am'] as const)('has no ICU plural or select in %s (Hermes has no Intl.PluralRules)', (locale) => {
    const offenders = leaves((messages[locale].mobile as unknown as { certificates: Tree }).certificates)
      .filter(([, text]) => /\{\s*\w+\s*,\s*(plural|selectordinal|select)/.test(text))
      .map(([key]) => key);
    expect(offenders).toEqual([]);
  });
  it('keeps the certificate sentences a printed page needs (shared with the web) in both languages', () => {
    for (const locale of ['en', 'am'] as const) {
      for (const key of ['headline', 'presented', 'earned', 'awardedOn', 'documentTitle'] as const) {
        expect(messages[locale].certificates.defaults[key].trim().length, `${locale} ${key}`).toBeGreaterThan(0);
      }
    }
  });
});
