import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join } from 'node:path';

import { describe, expect, it } from 'vitest';

import { messages } from '@school/i18n';

type Tree = { [key: string]: string | Tree };

const SRC = join(__dirname, '..', '..');

function sources(dir: string): string[] {
  return readdirSync(dir).flatMap((name) => {
    const path = join(dir, name);
    if (statSync(path).isDirectory()) return sources(path);
    return /\.(ts|tsx)$/.test(name) && !/\.test\.ts$/.test(name) ? [path] : [];
  });
}

function lookup(tree: Tree, key: string): string | undefined {
  let node: string | Tree | undefined = tree;
  for (const part of key.split('.')) {
    if (typeof node !== 'object' || !(part in node)) return undefined;
    node = node[part];
  }
  return typeof node === 'string' ? node : undefined;
}

/** The keys of M14c: the data saver and the shared "no connection or too slow" sentence. Every one is used by the code, exists in en and am, and has no ICU plural (Hermes). */
const PREFIXES = ['mobile.dataSaver.', 'mobile.network.'];

describe('the data saver and network catalog (M14c)', () => {
  const used = new Set<string>();
  for (const file of sources(SRC)) {
    for (const match of readFileSync(file, 'utf8').matchAll(/mobile\.(?:dataSaver|network)\.[A-Za-z0-9_]+/g)) used.add(match[0]);
  }

  it('finds the keys of the code', () => {
    expect(used.size).toBeGreaterThanOrEqual(5);
    expect([...used].every((key) => PREFIXES.some((prefix) => key.startsWith(prefix)))).toBe(true);
  });

  it.each(['en', 'am'] as const)('has every key the code uses, non-empty, in %s', (locale) => {
    const missing = [...used].filter((key) => !(lookup(messages[locale] as unknown as Tree, key) ?? '').trim());
    expect(missing).toEqual([]);
  });

  it.each(['en', 'am'] as const)('uses no plural or select in %s', (locale) => {
    const offenders = [...used].filter((key) => /\{\s*\w+\s*,\s*(plural|selectordinal|select)/.test(lookup(messages[locale] as unknown as Tree, key) ?? ''));
    expect(offenders).toEqual([]);
  });

  it('has no key that nothing uses', () => {
    const defined = (['dataSaver', 'network'] as const).flatMap((group) => Object.keys((messages.en.mobile as unknown as Record<string, Tree>)[group]!).map((name) => `mobile.${group}.${name}`));
    expect(defined.filter((key) => !used.has(key))).toEqual([]);
  });
});
