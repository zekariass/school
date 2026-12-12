import { readFileSync } from 'node:fs';
import { join } from 'node:path';

import { describe, expect, it } from 'vitest';

import { GROUP_NOTIFICATION_TYPES } from '@/lib/groups/notifications';
import { HOME_NOTIFICATION_TYPES } from '@/lib/home/notifications';
import { routeForPath } from '@/lib/notifications/routes';

import { REVIEW_NOTIFICATION_TYPES } from '@/lib/reviews/notifications';

import { LESSON_NOTIFICATION_TYPES, lessonNotificationRoute } from './notifications';

const ID = '3f9c2a10-1d2e-4b7a-9c11-0a1b2c3d4e5f';
const HOME = '/(guardian)/home';
const TUTOR_HOME = '/(teacher)/classes';

/** The seed of notification types (the backend's), read as text so a new TUTORING_ type cannot be forgotten here. */
const SEED = join(__dirname, '..', '..', '..', '..', 'backend', 'src', 'main', 'resources', 'db', 'migration', 'R__50_notification_types.sql');

const FAMILY_LESSON = `/tutoring/bookings/${ID}`;
const TUTOR_LESSON = `/tutoring/lessons/${ID}`;
const WALLET = '/tutoring/wallet';
const PAYOUT = `/tutoring/wallet/payouts/${ID}`;
const FAMILY_HOME = `/tutoring/home-requests/${ID}`;
const TUTOR_HOME_REQUEST = `/tutors/me/home-requests/${ID}`;
const ENROLMENT = `/tutoring/group-enrolments/${ID}`;
const SECTION = `/tutoring/teaching/group-sections/${ID}`;
const PLACE = `/tutoring/group-places/${ID}`;

/**
 * Every TUTORING_ notification type with the paths the backend sends for it (LessonNotices, PayoutNotices, GroupNotices,
 * HomeRequestService) and the screen each opens on the phone.
 */
const TARGETS: Record<string, [path: string, route: string][]> = {
  TUTORING_BOOKING_CONFIRMED: [[FAMILY_LESSON, `/tutor-directory/lesson/${ID}`]],
  TUTORING_LESSON_BOOKED: [[TUTOR_LESSON, '/tutor-services/lessons']],
  TUTORING_PAYMENT_FAILED: [
    [FAMILY_LESSON, `/tutor-directory/lesson/${ID}`],
    [ENROLMENT, `/tutor-directory/group-enrolments/${ID}`],
  ],
  TUTORING_LESSON_CANCELLED: [
    [FAMILY_LESSON, `/tutor-directory/lesson/${ID}`],
    [TUTOR_LESSON, '/tutor-services/lessons'],
  ],
  TUTORING_REFUND_RECORDED: [
    [FAMILY_LESSON, `/tutor-directory/lesson/${ID}`],
    [ENROLMENT, `/tutor-directory/group-enrolments/${ID}`],
  ],
  TUTORING_LESSON_REMINDER: [
    [FAMILY_LESSON, `/tutor-directory/lesson/${ID}`],
    [TUTOR_LESSON, '/tutor-services/lessons'],
  ],
  TUTORING_LESSON_RESCHEDULED: [
    [FAMILY_LESSON, `/tutor-directory/lesson/${ID}`],
    [TUTOR_LESSON, '/tutor-services/lessons'],
  ],
  TUTORING_EARNINGS_RELEASED: [[WALLET, '/tutor-services/wallet']],
  TUTORING_GROUP_ENROLMENT_CONFIRMED: [[ENROLMENT, `/tutor-directory/group-enrolments/${ID}`]],
  TUTORING_GROUP_NEW_ENROLMENT: [[SECTION, `/tutor-services/group-sections/${ID}`]],
  TUTORING_GROUP_MIN_REACHED: [[SECTION, `/tutor-services/group-sections/${ID}`]],
  TUTORING_GROUP_FULL: [[SECTION, `/tutor-services/group-sections/${ID}`]],
  TUTORING_GROUP_BELOW_MINIMUM: [[SECTION, `/tutor-services/group-sections/${ID}`]],
  TUTORING_GROUP_SECTION_CANCELLED: [
    [SECTION, `/tutor-services/group-sections/${ID}`],
    [ENROLMENT, `/tutor-directory/group-enrolments/${ID}`],
  ],
  TUTORING_GROUP_ENROLMENT_CANCELLED: [
    [SECTION, `/tutor-services/group-sections/${ID}`],
    [ENROLMENT, `/tutor-directory/group-enrolments/${ID}`],
  ],
  TUTORING_GROUP_SESSION_REMINDER: [
    [SECTION, `/tutor-services/group-sections/${ID}`],
    [ENROLMENT, `/tutor-directory/group-enrolments/${ID}`],
  ],
  TUTORING_GROUP_SESSION_REFUNDED: [[ENROLMENT, `/tutor-directory/group-enrolments/${ID}`]],
  TUTORING_GROUP_SESSION_DISPUTED: [[SECTION, `/tutor-services/group-sections/${ID}`]],
  TUTORING_GROUP_DISPUTE_DECIDED: [
    [SECTION, `/tutor-services/group-sections/${ID}`],
    [ENROLMENT, `/tutor-directory/group-enrolments/${ID}`],
  ],
  TUTORING_GROUP_EARNING_REVERSED: [[WALLET, '/tutor-services/wallet']],
  // D67: a reviewer decided on one class; the tutor's list of classes shows the result
  TUTORING_GROUP_CLASS_REVIEWED: [[`/tutoring/teaching/group-classes/${ID}`, '/tutor-services/group-classes']],
  // M47d: classes at a home (the adult's place has its own path; the tutor's notices use the weekly time's)
  TUTORING_GROUP_PLACE_REQUESTED: [[SECTION, `/tutor-services/group-sections/${ID}`]],
  TUTORING_GROUP_PLACE_ACCEPTED: [[PLACE, `/tutor-directory/group-places/${ID}`]],
  TUTORING_GROUP_PLACE_DECLINED: [[PLACE, `/tutor-directory/group-places/${ID}`]],
  TUTORING_GROUP_PLACE_ENDED: [
    [PLACE, `/tutor-directory/group-places/${ID}`],
    [SECTION, `/tutor-services/group-sections/${ID}`],
  ],
  TUTORING_GROUP_VENUE_CHANGED: [[PLACE, `/tutor-directory/group-places/${ID}`]],
  TUTORING_HOME_REQUEST_RECEIVED: [[TUTOR_HOME_REQUEST, `/tutor-services/home-requests/${ID}`]],
  TUTORING_HOME_REQUEST_ACCEPTED: [
    [FAMILY_HOME, `/tutor-directory/home-requests/${ID}`],
    [TUTOR_HOME_REQUEST, `/tutor-services/home-requests/${ID}`],
  ],
  TUTORING_HOME_REQUEST_DECLINED: [
    [FAMILY_HOME, `/tutor-directory/home-requests/${ID}`],
    [TUTOR_HOME_REQUEST, `/tutor-services/home-requests/${ID}`],
  ],
  TUTORING_HOME_REQUEST_PROPOSED: [[FAMILY_HOME, `/tutor-directory/home-requests/${ID}`]],
  TUTORING_HOME_REQUEST_CANCELLED: [
    [FAMILY_HOME, `/tutor-directory/home-requests/${ID}`],
    [TUTOR_HOME_REQUEST, `/tutor-services/home-requests/${ID}`],
  ],
  TUTORING_HOME_REQUEST_EXPIRED: [
    [FAMILY_HOME, `/tutor-directory/home-requests/${ID}`],
    [TUTOR_HOME_REQUEST, `/tutor-services/home-requests/${ID}`],
  ],
  TUTORING_HOME_ADDRESS_SHARED: [[TUTOR_HOME_REQUEST, `/tutor-services/home-requests/${ID}`]],
  TUTORING_PAYOUT_ACCOUNT_VERIFIED: [[WALLET, '/tutor-services/wallet']],
  TUTORING_PAYOUT_ACCOUNT_REJECTED: [[WALLET, '/tutor-services/wallet']],
  TUTORING_PAYOUT_PAID: [[PAYOUT, '/tutor-services/wallet']],
  TUTORING_PAYOUT_REJECTED: [[PAYOUT, '/tutor-services/wallet']],
  TUTORING_PAYOUT_FAILED: [[PAYOUT, '/tutor-services/wallet']],
  // M50 (mapped by lib/reviews/notifications.ts; a class's reply goes to the enrolment, mapped by lib/groups)
  TUTORING_REVIEW_RECEIVED: [['/tutoring/teaching/reviews', '/tutor-services/reviews']],
  TUTORING_REVIEW_REPLIED: [
    [FAMILY_LESSON, `/tutor-directory/lesson/${ID}`],
    [ENROLMENT, `/tutor-directory/group-enrolments/${ID}`],
  ],
};

describe('every TUTORING_ notification type opens a screen of the phone', () => {
  const seeded = [...readFileSync(SEED, 'utf8').matchAll(/\('(TUTORING_[A-Z_]+)'/g)].map((m) => m[1] as string);

  it('lists exactly the types the backend seeds (a new type needs a row here)', () => {
    expect(seeded.length).toBeGreaterThan(25);
    expect(Object.keys(TARGETS).sort()).toEqual([...new Set(seeded)].sort());
  });

  for (const [type, targets] of Object.entries(TARGETS)) {
    it(`${type}`, () => {
      for (const [path, route] of targets) {
        expect(routeForPath(path, HOME)).toBe(route);
        // The tutor's phone and a push with a query or fragment (cut off) open the same screen.
        expect(routeForPath(`${path}?x=1#y`, TUTOR_HOME)).toBe(route);
        // Nobody signed in: nothing is opened.
        expect(routeForPath(path, null)).toBeNull();
      }
    });
  }

  it('keeps the exported type lists of the three modules inside the seed', () => {
    for (const type of [...GROUP_NOTIFICATION_TYPES, ...HOME_NOTIFICATION_TYPES, ...LESSON_NOTIFICATION_TYPES, ...REVIEW_NOTIFICATION_TYPES]) expect(seeded).toContain(type);
    // A type the backend seeds is in exactly the list of its module (so a new one cannot be forgotten).
    const listed = new Set<string>([...GROUP_NOTIFICATION_TYPES, ...HOME_NOTIFICATION_TYPES, ...LESSON_NOTIFICATION_TYPES, ...REVIEW_NOTIFICATION_TYPES]);
    expect([...listed].sort()).toEqual([...new Set(seeded)].sort());
  });
});

describe('the lesson and wallet paths', () => {
  it('open the family\'s lesson with its id and nothing else', () => {
    expect(routeForPath(`${FAMILY_LESSON}?name=Ada&amount=900`, HOME, { amount: 900, childName: 'Ada' })).toBe(`/tutor-directory/lesson/${ID}`);
  });

  it('open the tutor\'s lesson list and wallet with no id in the route', () => {
    expect(lessonNotificationRoute(TUTOR_LESSON)).toBe('/tutor-services/lessons');
    expect(lessonNotificationRoute(PAYOUT)).toBe('/tutor-services/wallet');
    expect(lessonNotificationRoute(PAYOUT)).not.toContain(ID);
  });

  it('follow nothing that is not exactly one of the paths with a UUID', () => {
    for (const path of [
      undefined,
      null,
      42,
      '',
      '/tutoring/bookings',
      '/tutoring/bookings/not-a-uuid',
      `/tutoring/bookings/${ID}/receipt`,
      `/tutoring/bookings/${ID}/../x`,
      '/tutoring/lessons/not-a-uuid',
      `/tutoring/lessons/${ID}/cancel`,
      '/tutoring/wallet/payouts',
      '/tutoring/wallet/payouts/not-a-uuid',
      `/tutoring/wallet/payouts/${ID}/withdraw`,
      '/tutoring/wallet/ledger',
      `https://evil.example/tutoring/bookings/${ID}`,
      `//evil.example/tutoring/bookings/${ID}`,
    ]) {
      expect(lessonNotificationRoute(path)).toBeNull();
      expect(routeForPath(path, HOME)).toBeNull();
    }
  });
});
