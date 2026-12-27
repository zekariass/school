import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join } from 'node:path';

import { describe, expect, it } from 'vitest';

import { messages } from '@school/i18n';

import { TRANSLATION_RUNTIME_KEYS } from './logic';

type Tree = { [key: string]: string | Tree };

const SRC = join(__dirname, '..', '..');
const ROOTS = [join(SRC, 'lib', 'translation'), join(SRC, 'components', 'translation')];

function sources(dir: string): string[] {
  return readdirSync(dir).flatMap((name) => {
    const path = join(dir, name);
    if (statSync(path).isDirectory()) return sources(path);
    return /\.(ts|tsx)$/.test(name) && !/\.test\.tsx?$/.test(name) ? [path] : [];
  });
}

function valueOf(tree: Tree, key: string): string | undefined {
  let node: string | Tree | undefined = tree;
  for (const part of key.split('.')) {
    if (typeof node !== 'object' || !(part in node)) return undefined;
    node = node[part];
  }
  return typeof node === 'string' ? node : undefined;
}

describe('the translation catalog on the phone', () => {
  const used = new Set<string>(TRANSLATION_RUNTIME_KEYS);
  for (const file of ROOTS.flatMap(sources)) {
    for (const match of readFileSync(file, 'utf8').matchAll(/'(translation\.[A-Za-z0-9_.]*[A-Za-z0-9_])'/g)) used.add(match[1]!);
  }

  it.each(['en', 'am'] as const)('has every key the control uses in %s, without an ICU plural (Hermes has no PluralRules)', (locale) => {
    const tree = messages[locale] as unknown as Tree;
    for (const key of used) {
      const value = valueOf(tree, key);
      expect(value, `${locale}: ${key}`).toBeTypeOf('string');
      expect(value, `${locale}: ${key}`).not.toMatch(/\{\s*\w+\s*,\s*plural/);
    }
  });

  it('lists every key the control picks at run time', () => {
    const tree = messages.en as unknown as Tree;
    const all = Object.keys((tree.translation as Tree) ?? {}).flatMap((key) => {
      const node = (tree.translation as Tree)[key];
      return typeof node === 'string' ? [`translation.${key}`] : Object.keys(node as Tree).map((sub) => `translation.${key}.${sub}`);
    });
    expect([...TRANSLATION_RUNTIME_KEYS].sort()).toEqual(all.sort());
  });
});
