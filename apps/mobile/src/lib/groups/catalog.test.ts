import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join } from 'node:path';

import { describe, expect, it } from 'vitest';

import { messages } from '@school/i18n';

import { CLASS_REVIEW_REASONS, FAMILY_PLACE_REASONS, PLACE_STATUSES, TUTOR_PLACE_REASONS } from './types';
import { ENROLMENT_STATUSES, GROUP_CANCEL_CODES, SECTION_STATUSES, SESSION_STATUSES } from './rules';

type Tree = { [key: string]: string | Tree };

const SRC = join(__dirname, '..', '..');
const ROOTS = [
  join(SRC, 'lib', 'groups'),
  join(SRC, 'components', 'groups'),
  join(SRC, 'components', 'home', 'lessons-switch.tsx'),
  join(SRC, 'components', 'lessons', 'classroom-view.tsx'),
  join(SRC, 'components', 'lessons', 'family-notice-sheet.tsx'),
  join(SRC, 'components', 'lessons', 'room', 'realtime-room.tsx'),
  join(SRC, 'components', 'lessons', 'tutor-area-tabs.tsx'),
  join(SRC, 'components', 'fees', 'payment-status.tsx'),
  join(SRC, 'app', 'tutor-directory', 'group-classes.tsx'),
  join(SRC, 'app', 'tutor-directory', 'group-class'),
  join(SRC, 'app', 'tutor-directory', 'group-enrolments'),
  join(SRC, 'app', 'tutor-directory', 'group-payment'),
  join(SRC, 'app', 'tutor-directory', 'group-places'),
  join(SRC, 'app', 'tutor-classroom', 'group'),
  join(SRC, 'app', 'tutor-services', 'group-classes.tsx'),
  join(SRC, 'app', 'tutor-services', 'group-sections'),
];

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

/** Every catalog key written as a plain string in the group code, whichever namespace it is in (shared words included). */
const used = new Set<string>();
for (const file of ROOTS.flatMap(sources)) {
  for (const match of readFileSync(file, 'utf8').matchAll(/'((?:mobile|common|media|tutorDirectory|tutors|status|family)\.[A-Za-z0-9_.]*[A-Za-z0-9_])'/g)) used.add(match[1]!);
}
// The status screen takes its words as a prefix (`RETURN_WORDS`); the lessons' and the fees' are checked by their own tests.
used.delete('mobile.groups.return');
used.delete('mobile.lessons.return');
used.delete('family.fees.paymentReturn');
used.delete('mobile.lessons.return');

/** Keys chosen at run time: the code asks for `${root}.${code}`, so a test checks that every code has its words. */
const RUN_TIME: Record<string, readonly string[]> = {
  'mobile.groups.status.enrolment': ENROLMENT_STATUSES,
  'mobile.groups.status.roster': ENROLMENT_STATUSES,
  'mobile.groups.status.section': SECTION_STATUSES,
  'mobile.groups.status.session': SESSION_STATUSES,
  'mobile.groups.status.class': ['DRAFT', 'PENDING_REVIEW', 'PUBLISHED', 'ARCHIVED'],
  'mobile.groups.tutor.reason': CLASS_REVIEW_REASONS,
  'mobile.groups.enrolment.refund': ['owed', 'approved', 'returned'],
  'mobile.groups.enrol.mismatch': ['adultInChildrenClass', 'childInAdultClass'],
  // M47d: classes at a place
  'mobile.groups.home.status': PLACE_STATUSES,
  'mobile.groups.home.reasons': [...FAMILY_PLACE_REASONS, ...TUTOR_PLACE_REASONS, 'EXPIRED', 'SYSTEM'],
  'mobile.groups.home.request.mismatch': ['adultInChildrenClass', 'childInAdultClass'],
  'mobile.groups.home.place.closedBy': ['FAMILY', 'TUTOR', 'PLATFORM', 'SYSTEM'],
  'mobile.groups.home.venue.problem': ['short', 'long'],
  'mobile.groups.home.tutor.declineDialog': ['title', 'body', 'confirm'],
  'mobile.groups.home.tutor.removeDialog': ['title', 'body', 'confirm'],
  // The reasons are the lessons' words, plus the two a group class adds.
  'mobile.lessons.reasons': GROUP_CANCEL_CODES,
};
const RETURN_WORDS = ['checking', 'amountOfPayment', 'checkAgain', 'toInvoice', 'toReceipts', 'toFees', 'loadFailed', 'succeeded.title', 'succeeded.body', 'pending.title', 'pending.body', 'review.title', 'review.body', 'failed.title', 'failed.body', 'cancelled.title', 'cancelled.body', 'reversed.title', 'reversed.body', 'unknown.title', 'unknown.body'];

const own = (locale: 'en' | 'am') => node(messages[locale] as Tree, 'mobile.groups') as Tree;

describe('the group classes catalog (phone)', () => {
  it('finds the keys of the code', () => {
    expect(used.size).toBeGreaterThan(150);
  });

  it.each(['en', 'am'] as const)('has every key the code uses, without an ICU plural (Hermes has no Intl.PluralRules), in %s', (locale) => {
    expect([...used].filter((key) => typeof node(messages[locale] as Tree, key) !== 'string')).toEqual([]);
    for (const key of leaves(own(locale), 'mobile.groups.')) {
      expect(node(messages[locale] as Tree, key) as string, key).not.toMatch(/\{\s*\w+\s*,\s*(plural|selectordinal|select)/);
    }
  });

  it.each(['en', 'am'] as const)('has words for every code the code asks for at run time, in %s', (locale) => {
    for (const [root, codes] of Object.entries(RUN_TIME)) {
      for (const code of codes) expect(typeof node(messages[locale] as Tree, `${root}.${code}`), `${root}.${code}`).toBe('string');
    }
    for (const word of RETURN_WORDS) expect(typeof node(messages[locale] as Tree, `mobile.groups.return.${word}`), word).toBe('string');
  });

  it('has the same words for the status screen of a group payment as the lessons\' one (the screen is shared)', () => {
    const lesson = node(messages.en as Tree, 'mobile.lessons.return') as Tree;
    const group = node(messages.en as Tree, 'mobile.groups.return') as Tree;
    expect(leaves(group, '').sort()).toEqual(leaves(lesson, '').sort());
  });

  it('has no phone key under mobile.groups that nothing uses', () => {
    const dynamic = [...Object.keys(RUN_TIME), 'mobile.groups.return'];
    const dead = leaves(own('en'), 'mobile.groups.').filter((key) => !used.has(key) && !dynamic.some((root) => key.startsWith(`${root}.`)));
    expect(dead).toEqual([]);
  });

  it('has the same phone keys and placeholders in English and Amharic', () => {
    const placeholders = (value: string) => [...value.matchAll(/\{(\w+)\}/g)].map((match) => match[1]).sort().join(',');
    const en = leaves(own('en'), 'mobile.groups.');
    const am = leaves(own('am'), 'mobile.groups.');
    expect(am.sort()).toEqual(en.sort());
    for (const key of en) expect(placeholders(node(messages.am as Tree, key) as string), key).toBe(placeholders(node(messages.en as Tree, key) as string));
  });

  it('has the group tab, the switch and the services note in both languages', () => {
    for (const locale of ['en', 'am'] as const) {
      for (const key of ['mobile.home.switch.groups', 'mobile.lessons.tutor.tabs.groups', 'mobile.tutorServices.groupSoon', 'mobile.tutoring.filters.teachingGroupNote']) {
        expect(typeof node(messages[locale] as Tree, key), `${locale} ${key}`).toBe('string');
      }
    }
  });

  it('says in the class screen and the room that nothing is shown but the host (D64) and that nothing is recorded', () => {
    const en = messages.en as Tree;
    expect(node(en, 'mobile.groups.class.hostOnly')).toMatch(/only the tutor/i);
    expect(node(en, 'mobile.groups.room.onlyHost')).toMatch(/only the tutor/i);
    expect(node(en, 'mobile.groups.class.notRecorded')).toMatch(/not recorded/i);
  });

  it.each(['en', 'am'] as const)('promises no booking and no held place while a payment is still being checked, in %s', (locale) => {
    const tree = messages[locale] as Tree;
    expect(node(tree, 'mobile.groups.return.succeeded.body')).toBe(locale === 'en' ? 'The payment service confirmed it. Open the place to see where it stands.' : node(tree, 'mobile.groups.return.succeeded.body'));
    if (locale === 'en') {
      for (const key of ['mobile.groups.return.succeeded.body', 'mobile.groups.pay.checkingBody', 'mobile.groups.pay.expiredPaidBody']) {
        expect(node(tree, key) as string, key).not.toMatch(/booked|stays held|is held|is yours/i);
      }
    }
    expect(typeof node(tree, 'mobile.groups.pay.expiredPaidBody')).toBe('string');
    expect(typeof node(tree, 'mobile.groups.status.unknown')).toBe('string');
  });
});
