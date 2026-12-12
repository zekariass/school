import { describe, expect, it } from 'vitest';

import { routeForPath } from '@/lib/notifications/routes';

import { GROUP_NOTIFICATION_TYPES, groupNotificationRoute } from './notifications';

const ID = '3f9c2a10-1d2e-4b7a-9c11-0a1b2c3d4e5f';

describe('group class notification paths', () => {
  it('opens the family\'s enrolment from /tutoring/group-enrolments/{id}', () => {
    expect(groupNotificationRoute(`/tutoring/group-enrolments/${ID}`)).toBe(`/tutor-directory/group-enrolments/${ID}`);
  });

  it('opens the tutor\'s weekly time from /tutoring/teaching/group-sections/{id}', () => {
    expect(groupNotificationRoute(`/tutoring/teaching/group-sections/${ID}`)).toBe(`/tutor-services/group-sections/${ID}`);
  });

  it('opens the adult\'s place of a class at a home from /tutoring/group-places/{id} (M47d)', () => {
    expect(groupNotificationRoute(`/tutoring/group-places/${ID}`)).toBe(`/tutor-directory/group-places/${ID}`);
    expect(routeForPath(`/tutoring/group-places/${ID}?venue=x#y`, '/(guardian)/home')).toBe(`/tutor-directory/group-places/${ID}`);
    expect(routeForPath(`/tutoring/group-places/${ID}`, null)).toBeNull();
    for (const type of ['TUTORING_GROUP_PLACE_REQUESTED', 'TUTORING_GROUP_PLACE_ACCEPTED', 'TUTORING_GROUP_PLACE_DECLINED', 'TUTORING_GROUP_PLACE_ENDED', 'TUTORING_GROUP_VENUE_CHANGED']) {
      expect(GROUP_NOTIFICATION_TYPES).toContain(type);
    }
    for (const path of ['/tutoring/group-places', '/tutoring/group-places/not-a-uuid', `/tutoring/group-places/${ID}/venue`, `/tutoring/group-places/${ID}/cancel`, `//evil.example/tutoring/group-places/${ID}`]) {
      expect(groupNotificationRoute(path)).toBeNull();
    }
  });

  it('opens the tutor\'s list of classes from /tutoring/teaching/group-classes/{id} (D67) and puts no id in the route', () => {
    expect(groupNotificationRoute(`/tutoring/teaching/group-classes/${ID}`)).toBe('/tutor-services/group-classes');
    expect(routeForPath(`/tutoring/teaching/group-classes/${ID}?x=1#y`, '/(teacher)/classes')).toBe('/tutor-services/group-classes');
    expect(routeForPath(`/tutoring/teaching/group-classes/${ID}`, null)).toBeNull();
    expect(GROUP_NOTIFICATION_TYPES).toContain('TUTORING_GROUP_CLASS_REVIEWED');
    for (const path of ['/tutoring/teaching/group-classes', '/tutoring/teaching/group-classes/not-a-uuid', `/tutoring/teaching/group-classes/${ID}/submit`]) {
      expect(groupNotificationRoute(path)).toBeNull();
    }
  });

  it('follows nothing that is not exactly one of the paths with a UUID', () => {
    for (const path of [
      undefined,
      null,
      42,
      '',
      '/tutoring/group-enrolments',
      '/tutoring/group-enrolments/not-a-uuid',
      `/tutoring/group-enrolments/${ID}/cancel`,
      `/tutoring/group-enrolments/${ID}?x=1`,
      `/tutoring/group-enrolments/${ID}#a`,
      `https://evil.example/tutoring/group-enrolments/${ID}`,
      `//evil.example/tutoring/group-enrolments/${ID}`,
      `/tutoring/teaching/group-sections/${ID}/publish`,
      `/tutoring/group-sections/${ID}`,
    ]) {
      expect(groupNotificationRoute(path)).toBeNull();
    }
  });

  it('puts the id and nothing else into the route (no name, time, price or reason)', () => {
    expect(groupNotificationRoute(`/tutoring/group-enrolments/${ID}`)).not.toMatch(/\?|#/);
    expect(GROUP_NOTIFICATION_TYPES).toContain('TUTORING_GROUP_SESSION_REMINDER');
    expect(GROUP_NOTIFICATION_TYPES).toContain('TUTORING_GROUP_NEW_ENROLMENT');
  });

  it('is wired into the notification path mapper, for a person who has a home and nobody else', () => {
    expect(routeForPath(`/tutoring/group-enrolments/${ID}`, '/(guardian)/home')).toBe(`/tutor-directory/group-enrolments/${ID}`);
    expect(routeForPath(`/tutoring/teaching/group-sections/${ID}`, '/(teacher)/classes')).toBe(`/tutor-services/group-sections/${ID}`);
    expect(routeForPath(`/tutoring/group-enrolments/${ID}`, null)).toBeNull();
    // The query and the fragment of a push path are cut off by the mapper and never reach the route.
    expect(routeForPath(`/tutoring/group-enrolments/${ID}?child=Ada#x`, '/(guardian)/home')).toBe(`/tutor-directory/group-enrolments/${ID}`);
  });
});
