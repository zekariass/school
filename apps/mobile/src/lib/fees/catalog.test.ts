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

const mobileFees = (locale: 'en' | 'am') => (messages[locale].mobile as unknown as { fees: Tree }).fees;

// The whole app: the child's tile (app/child) and the home card use keys of this catalog too.
const fileSet = sources(SRC);
const used = new Set<string>();
for (const file of fileSet) {
  const source = readFileSync(file, 'utf8');
  for (const match of source.matchAll(/(?:mobile\.fees|family\.fees|school\.fees)\.[A-Za-z0-9_.]*[A-Za-z0-9_]/g)) {
    // `school.fees.invoiceStatus.${status}`: the key is finished at run time, its values are listed in DYNAMIC below.
    if (source.slice(match.index + match[0].length, match.index + match[0].length + 3) === '.${') continue;
    // The status screen is shared with the tutoring lessons (M46): it takes the root as a prefix and appends the key.
    if (match[0] === 'family.fees.paymentReturn') continue;
    used.add(match[0]);
  }
}

/** Keys chosen at run time (a status, a method, an outcome, a state): every value the code can pick. */
const DYNAMIC = [
  ...(['DRAFT', 'ISSUED', 'PARTIALLY_PAID', 'PAID', 'OVERDUE', 'VOID', 'CANCELLED'] as const).map((s) => `school.fees.invoiceStatus.${s}`),
  ...(['ONLINE', 'CASH', 'CHEQUE', 'BANK_DEPOSIT_SLIP'] as const).map((s) => `school.fees.methods.${s}`),
  ...(['paid', 'partly', 'open'] as const).map((s) => `mobile.fees.installmentState.${s}`),
  ...(['succeeded', 'pending', 'review', 'failed', 'cancelled', 'reversed'] as const).flatMap((o) => [`family.fees.paymentReturn.${o}.title`, `family.fees.paymentReturn.${o}.body`]),
  'school.fees.receiptStatus.VOIDED',
  ...(['OVERPAYMENT', 'APPLIED', 'RETURNED', 'REVERSAL'] as const).map((s) => `family.fees.credit.kinds.${s}`),
  ...(['MOBILE_MONEY', 'BANK_TRANSFER', 'CHEQUE', 'CASH'] as const).map((s) => `school.fees.returnMethods.${s}`),
];
const written = [...used];

describe('the fees catalog on the phone', () => {
  it('finds the keys of the code', () => {
    expect(used.size).toBeGreaterThan(60);
  });
  it.each(['en', 'am'] as const)('has every key the code uses, in %s', (locale) => {
    expect([...written, ...DYNAMIC].filter((key) => !has(messages[locale] as unknown as Tree, key))).toEqual([]);
  });
  it('has no mobile.fees key the code does not use (a dead message is a translation to review for nothing)', () => {
    const everything = new Set([...used, ...DYNAMIC]);
    const all = leaves(mobileFees('en'), 'mobile.fees.').map(([key]) => key);
    expect(all.filter((key) => !everything.has(key))).toEqual([]);
  });
  it('has the same keys and the same placeholders in en and am', () => {
    const en = new Map(leaves(mobileFees('en')));
    const am = new Map(leaves(mobileFees('am')));
    expect([...am.keys()].sort()).toEqual([...en.keys()].sort());
    const placeholders = (value: string) => [...value.matchAll(/\{(\w+)\}/g)].map((match) => match[1]).sort();
    for (const [key, value] of en) expect(placeholders(am.get(key)!), key).toEqual(placeholders(value));
  });
  it.each(['en', 'am'] as const)('has no ICU plural or select in %s for any key the phone uses (Hermes has no Intl.PluralRules)', (locale) => {
    const offenders = [...written, ...DYNAMIC].filter((key) => {
      let node: string | Tree | undefined = messages[locale] as unknown as Tree;
      for (const part of key.split('.')) node = typeof node === 'object' ? node[part] : undefined;
      return typeof node === 'string' && /\{\s*\w+\s*,\s*(plural|selectordinal|select)/.test(node);
    });
    expect(offenders).toEqual([]);
  });
  it('holds no address or link in any new message', () => {
    for (const [key, value] of leaves(mobileFees('en'))) expect(value, key).not.toMatch(/@|https?:\/\//);
  });
});
