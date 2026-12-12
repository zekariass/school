import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join } from 'node:path';

import { describe, expect, it } from 'vitest';

import { messages } from '@school/i18n';

import { SUMMARIES } from './rules';
import { ACCOUNT_REJECT_REASONS, ACCOUNT_STATUSES, PAYOUT_FAIL_REASONS, PAYOUT_REJECT_REASONS, PAYOUT_STATUSES } from './types';

type Tree = { [key: string]: string | Tree };

const SRC = join(__dirname, '..', '..');
const ROOTS = [join(SRC, 'lib', 'payouts'), join(SRC, 'components', 'payouts')];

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
  for (const match of readFileSync(file, 'utf8').matchAll(/'((?:mobile\.[A-Za-z]+|common|status)\.[A-Za-z0-9_.]*[A-Za-z0-9_])'/g)) used.add(match[1]!);
}

const NUMBER_PROBLEMS = ['required', 'characters', 'length', 'pattern'];
const AMOUNT_PROBLEMS = ['required', 'invalid', 'ambiguous', 'belowMinimum', 'aboveAvailable'];
const STEPS = ['requested', 'approved', 'paid', 'rejected', 'failed', 'withdrawn'];
const STEP_STATES = ['done', 'current', 'todo', 'stopped'];

/** Keys chosen at run time: the code asks for `${root}.${code}`, so a test checks that every code has its words. */
const RUN_TIME: Record<string, readonly string[]> = {
  'mobile.payouts.status': PAYOUT_STATUSES,
  'mobile.payouts.summary': SUMMARIES,
  'mobile.payouts.rejectReason': PAYOUT_REJECT_REASONS,
  'mobile.payouts.failReason': PAYOUT_FAIL_REASONS,
  'mobile.payouts.accountReject': ACCOUNT_REJECT_REASONS,
  'mobile.payouts.request.blocked': ['open', 'noAccount', 'notEnough'],
  'mobile.payouts.request.problem.amount': AMOUNT_PROBLEMS,
  'mobile.payouts.account.problem.number': NUMBER_PROBLEMS,
  'mobile.payouts.account.problem.holder': ['required', 'length'],
  'mobile.payouts.timeline': STEPS,
  'mobile.payouts.timeline.state': STEP_STATES,
};

const own = (locale: 'en' | 'am') => node(messages[locale] as Tree, 'mobile.payouts') as Tree;
const text = (locale: 'en' | 'am', key: string) => node(messages[locale] as Tree, key) as string;

describe('the tutor payouts catalog (phone)', () => {
  it('finds the keys of the code', () => {
    expect([...used].filter((key) => key.startsWith('mobile.payouts.')).length).toBeGreaterThan(40);
  });

  it.each(['en', 'am'] as const)('has every key the code uses, in %s', (locale) => {
    expect([...used].filter((key) => typeof node(messages[locale] as Tree, key) !== 'string')).toEqual([]);
  });

  it.each(['en', 'am'] as const)('has no ICU plural (Hermes has no Intl.PluralRules), in %s', (locale) => {
    for (const key of leaves(own(locale), 'mobile.payouts.')) expect(text(locale, key), key).not.toMatch(/\{\s*\w+\s*,\s*(plural|selectordinal|select)/);
  });

  it.each(['en', 'am'] as const)('has words for every code the code asks for at run time, in %s', (locale) => {
    for (const [root, codes] of Object.entries(RUN_TIME)) {
      for (const code of codes) expect(typeof node(messages[locale] as Tree, `${root}.${code}`), `${root}.${code}`).toBe('string');
    }
    for (const status of ACCOUNT_STATUSES) {
      expect(typeof node(messages[locale] as Tree, `mobile.payouts.accountStatus.${status}.label`), status).toBe('string');
      expect(typeof node(messages[locale] as Tree, `mobile.payouts.accountStatus.${status}.meaning`), status).toBe('string');
    }
  });

  it('has no phone key under mobile.payouts that nothing uses', () => {
    const dynamic = [...Object.keys(RUN_TIME), 'mobile.payouts.accountStatus'];
    const dead = leaves(own('en'), 'mobile.payouts.').filter((key) => !used.has(key) && !dynamic.some((root) => key.startsWith(`${root}.`)));
    expect(dead).toEqual([]);
  });

  it('has the same keys and placeholders in English and Amharic', () => {
    const placeholders = (value: string) => [...value.matchAll(/\{(\w+)\}/g)].map((match) => match[1]).sort().join(',');
    const en = leaves(own('en'), 'mobile.payouts.');
    const am = leaves(own('am'), 'mobile.payouts.');
    expect([...am].sort()).toEqual([...en].sort());
    for (const key of en) expect(placeholders(text('am', key)), key).toBe(placeholders(text('en', key)));
  });

  it('no longer says payouts are coming later (the wallet has them now)', () => {
    expect(node(messages.en as Tree, 'mobile.lessons.wallet.payoutsSoon')).toBeUndefined();
    expect(node(messages.am as Tree, 'mobile.lessons.wallet.payoutsSoon')).toBeUndefined();
  });

  it('keeps the payout steps honest in words: a transfer is made by hand by platform finance, never promised by the app', () => {
    expect(text('en', 'mobile.payouts.request.hint')).toMatch(/by hand/i);
    expect(text('en', 'mobile.payouts.summary.paid')).toMatch(/recorded/i);
  });

  it('explains the second approval only as a consequence, never names a limit', () => {
    for (const locale of ['en', 'am'] as const) {
      for (const key of leaves(own(locale), 'mobile.payouts.')) expect(text(locale, key), key).not.toMatch(/threshold|ከፍተኛ ገደብ/i);
    }
  });
});
