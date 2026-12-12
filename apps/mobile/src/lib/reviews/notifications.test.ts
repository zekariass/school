import { describe, expect, it } from 'vitest';

import { routeForPath } from '@/lib/notifications/routes';

import { REVIEW_NOTIFICATION_TYPES, TUTOR_REVIEWS_ROUTE, reviewNotificationRoute } from './notifications';

const ID = '3f9c2a10-1d2e-4b7a-9c11-0a1b2c3d4e5f';

describe('review notification paths', () => {
  it('opens the tutor\'s Reviews screen for a new review (the path carries nothing of the review)', () => {
    expect(reviewNotificationRoute('/tutoring/teaching/reviews')).toBe(TUTOR_REVIEWS_ROUTE);
    expect(TUTOR_REVIEWS_ROUTE).toBe('/tutor-services/reviews');
  });

  it('opens the lesson of the family for a reply to a lesson review', () => {
    expect(reviewNotificationRoute(`/tutoring/bookings/${ID}`)).toBe(`/tutor-directory/lesson/${ID}`);
  });

  it('follows nothing that is not exactly one of the two paths with a UUID', () => {
    for (const path of [
      undefined,
      null,
      42,
      '',
      '/tutoring/bookings',
      '/tutoring/bookings/not-a-uuid',
      `/tutoring/bookings/${ID}/review`,
      `/tutoring/bookings/${ID}?rating=5`,
      `/tutoring/bookings/${ID}#a`,
      `https://evil.example/tutoring/bookings/${ID}`,
      `//evil.example/tutoring/bookings/${ID}`,
      '/tutoring/teaching/reviews/',
      `/tutoring/teaching/reviews/${ID}`,
      '/tutoring/teaching/reviews?x=1',
    ]) {
      expect(reviewNotificationRoute(path)).toBeNull();
    }
  });

  it('puts the id and nothing else into the route (no rating, words, name or reason)', () => {
    expect(reviewNotificationRoute(`/tutoring/bookings/${ID}`)).not.toMatch(/\?|#/);
    expect(REVIEW_NOTIFICATION_TYPES).toEqual(['TUTORING_REVIEW_RECEIVED', 'TUTORING_REVIEW_REPLIED']);
  });

  it('is wired into the notification path mapper, for a person who has a home and nobody else', () => {
    expect(routeForPath('/tutoring/teaching/reviews', '/(teacher)/classes')).toBe('/tutor-services/reviews');
    expect(routeForPath('/tutoring/teaching/reviews', null)).toBeNull();
    expect(routeForPath(`/tutoring/bookings/${ID}`, '/(guardian)/home')).toBe(`/tutor-directory/lesson/${ID}`);
    expect(routeForPath(`/tutoring/bookings/${ID}`, null)).toBeNull();
    // The class's reply goes to the enrolment, by the group classes' own mapping.
    expect(routeForPath(`/tutoring/group-enrolments/${ID}`, '/(guardian)/home')).toBe(`/tutor-directory/group-enrolments/${ID}`);
    // The query and the fragment of a push path are cut off by the mapper and never reach the route.
    expect(routeForPath(`/tutoring/bookings/${ID}?rating=5#x`, '/(guardian)/home')).toBe(`/tutor-directory/lesson/${ID}`);
  });
});
