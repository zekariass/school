import { describe, expect, it } from 'vitest';

import { routeForPath } from '@/lib/notifications/routes';

import { HOME_NOTIFICATION_TYPES, homeRequestRoute } from './notifications';

const ID = '3f9c2a10-1d2e-4b7a-9c11-0a1b2c3d4e5f';

describe('home request notification paths', () => {
  it('opens the family\'s request from /tutoring/home-requests/{id}', () => {
    expect(homeRequestRoute(`/tutoring/home-requests/${ID}`)).toBe(`/tutor-directory/home-requests/${ID}`);
  });

  it('opens the tutor\'s request from the API path /tutors/me/home-requests/{id}', () => {
    expect(homeRequestRoute(`/tutors/me/home-requests/${ID}`)).toBe(`/tutor-services/home-requests/${ID}`);
  });

  it('follows nothing that is not exactly one of the two paths with a UUID', () => {
    for (const path of [
      undefined,
      null,
      42,
      '',
      '/tutoring/home-requests',
      '/tutoring/home-requests/not-a-uuid',
      `/tutoring/home-requests/${ID}/address`,
      `/tutoring/home-requests/${ID}?x=1`,
      `/tutoring/home-requests/${ID}#a`,
      `https://evil.example/tutoring/home-requests/${ID}`,
      `//evil.example/tutoring/home-requests/${ID}`,
      `/tutors/me/home-requests/${ID}/address`,
      `/tutors/home-requests/${ID}`,
    ]) {
      expect(homeRequestRoute(path)).toBeNull();
    }
  });

  it('puts the id and nothing else into the route (no name, area, time or address)', () => {
    expect(homeRequestRoute(`/tutoring/home-requests/${ID}`)).toBe(`/tutor-directory/home-requests/${ID}`);
    expect(HOME_NOTIFICATION_TYPES).toContain('TUTORING_HOME_ADDRESS_SHARED');
    expect(HOME_NOTIFICATION_TYPES).toHaveLength(7);
  });

  it('is followed by the notification router for a signed-in person, and by nobody else', () => {
    expect(routeForPath(`/tutoring/home-requests/${ID}`, '/(guardian)/home')).toBe(`/tutor-directory/home-requests/${ID}`);
    expect(routeForPath(`/tutors/me/home-requests/${ID}`, '/(teacher)/classes')).toBe(`/tutor-services/home-requests/${ID}`);
    expect(routeForPath(`/tutoring/home-requests/${ID}`, null)).toBeNull();
  });
});
