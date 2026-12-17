import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join } from 'node:path';

import { describe, expect, it } from 'vitest';

import { messages } from '@school/i18n';

import { AGE_BANDS, BOOKING_STATUSES, CANCEL_CODES, ENTRY_TYPES, RECEIPT_FIELDS } from './rules';
import { DISPUTE_REASONS } from './types';

type Tree = { [key: string]: string | Tree };

const SRC = join(__dirname, '..', '..');
const ROOTS = [join(SRC, 'lib', 'lessons'), join(SRC, 'components', 'lessons'), join(SRC, 'app', 'tutor-classroom'), join(SRC, 'app', 'tutor-directory'), join(SRC, 'app', 'tutor-services'), join(SRC, 'components', 'fees', 'payment-status.tsx')];

function sources(path: string): string[] {
  if (statSync(path).isFile()) return [path];
  return readdirSync(path).flatMap((name) => {
    const child = join(path, name);
    if (statSync(child).isDirectory()) return sources(child);
    return /\.(ts|tsx)$/.test(name) && !/\.test\.tsx?$/.test(name) ? [child] : [];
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
  for (const match of readFileSync(file, 'utf8').matchAll(/'((?:mobile\.lessons|mobile\.tutoring|mobile\.tutorDirectory|mobile\.tutorServices|common)\.[A-Za-z0-9_.]*[A-Za-z0-9_])'/g)) used.add(match[1]!);
}

/** Keys chosen at run time: the code asks for `${root}.${code}`, so a test checks that every code has its words. */
// The status screen takes the root as a prefix (see `RETURN_WORDS`).
used.delete('mobile.lessons.return');

const RUN_TIME: Record<string, readonly string[]> = {
  'mobile.lessons.status': BOOKING_STATUSES,
  'mobile.lessons.reasons': CANCEL_CODES,
  'mobile.lessons.dispute.reasons': DISPUTE_REASONS,
  'mobile.lessons.tutor.ageBand': AGE_BANDS,
  'mobile.lessons.wallet.entry': [...ENTRY_TYPES, 'OTHER'],
  'mobile.lessons.cancelledBy': ['FAMILY', 'TUTOR', 'PLATFORM'],
  'mobile.lessons.refund': ['owed', 'approved', 'returned'],
  'mobile.lessons.receipt.fields': RECEIPT_FIELDS,
  'mobile.lessons.dispute.outcome': ['COMPLETED', 'REFUNDED'],
};
const RETURN_WORDS = ['checking', 'amountOfPayment', 'checkAgain', 'toInvoice', 'toReceipts', 'toFees', 'loadFailed', 'succeeded.title', 'succeeded.body', 'pending.title', 'pending.body', 'review.title', 'review.body', 'failed.title', 'failed.body', 'cancelled.title', 'cancelled.body', 'reversed.title', 'reversed.body', 'unknown.title', 'unknown.body'];

const own = (locale: 'en' | 'am') => node(messages[locale] as Tree, 'mobile.lessons') as Tree;

describe('the individual lessons catalog (phone)', () => {
  it('finds the keys of the code', () => {
    expect(used.size).toBeGreaterThan(120);
  });

  it.each(['en', 'am'] as const)('has every key the code uses, without an ICU plural (Hermes has no Intl.PluralRules), in %s', (locale) => {
    expect([...used].filter((key) => typeof node(messages[locale] as Tree, key) !== 'string')).toEqual([]);
    for (const key of leaves(own(locale), 'mobile.lessons.')) {
      expect(node(messages[locale] as Tree, key) as string, key).not.toMatch(/\{\s*\w+\s*,\s*(plural|selectordinal|select)/);
    }
  });

  it.each(['en', 'am'] as const)('has words for every code the code asks for at run time, in %s', (locale) => {
    for (const [root, codes] of Object.entries(RUN_TIME)) {
      for (const code of codes) expect(typeof node(messages[locale] as Tree, `${root}.${code}`), `${root}.${code}`).toBe('string');
    }
    for (const word of RETURN_WORDS) expect(typeof node(messages[locale] as Tree, `mobile.lessons.return.${word}`), word).toBe('string');
  });

  it('has the same words for the status screen of a lesson payment as the school fees\' one (the screen is shared)', () => {
    const fees = node(messages.en as Tree, 'family.fees.paymentReturn') as Tree;
    const lesson = node(messages.en as Tree, 'mobile.lessons.return') as Tree;
    for (const word of RETURN_WORDS) expect(typeof node(lesson, word), word).toBe('string');
    for (const word of ['checking', 'amountOfPayment', 'checkAgain', 'toInvoice', 'toReceipts', 'toFees', 'loadFailed']) expect(typeof node(fees, word), word).toBe('string');
  });

  it('has no phone key under mobile.lessons that nothing uses', () => {
    const dynamic = [...Object.keys(RUN_TIME), 'mobile.lessons.return'];
    const dead = leaves(own('en'), 'mobile.lessons.').filter((key) => !used.has(key) && !dynamic.some((root) => key.startsWith(`${root}.`)));
    expect(dead).toEqual([]);
  });

  it('has the same phone keys and placeholders in English and Amharic', () => {
    const placeholders = (value: string) => [...value.matchAll(/\{(\w+)\}/g)].map((match) => match[1]).sort().join(',');
    const en = leaves(own('en'), 'mobile.lessons.');
    const am = leaves(own('am'), 'mobile.lessons.');
    expect(am.sort()).toEqual(en.sort());
    for (const key of en) expect(placeholders(node(messages.am as Tree, key) as string), key).toBe(placeholders(node(messages.en as Tree, key) as string));
  });
});
