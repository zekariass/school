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

function leaves(tree: Tree, path = ''): [string, string][] {
  return Object.entries(tree).flatMap(([key, value]) => (typeof value === 'string' ? [[`${path}${key}`, value] as [string, string]] : leaves(value, `${path}${key}.`)));
}

describe('the library catalog', () => {
  const used = new Set(sources(SRC).flatMap((file) => [...readFileSync(file, 'utf8').matchAll(/mobile\.library\.[A-Za-z0-9_.]*[A-Za-z0-9_]/g)].map((match) => match[0])));

  it.each(['en', 'am'] as const)('holds exactly the keys the code uses, plural-free, in %s', (locale) => {
    const all = leaves((messages[locale].mobile as unknown as { library: Tree }).library, 'mobile.library.');
    expect(all.map(([key]) => key).sort()).toEqual([...used].sort());
    expect(all.filter(([, text]) => /,\s*(plural|select)/.test(text))).toEqual([]);
  });
});
