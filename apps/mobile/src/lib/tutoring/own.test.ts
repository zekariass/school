import { describe, expect, it } from 'vitest';

import { ApiRequestError } from '@/lib/api-error';

import { showsServicesEntry, tutorGate } from './own';

describe('who sees the tutor\'s own screens', () => {
  it('is a tutor with a profile where the marketplace is on, as the API says', () => {
    expect(tutorGate(undefined)).toBe('loading');
    expect(tutorGate({ enabled: true, hasProfile: true })).toBe('open');
    expect(tutorGate({ enabled: false, hasProfile: true })).toBe('hidden');
    expect(tutorGate({ enabled: true, hasProfile: false })).toBe('hidden');
    expect(tutorGate(undefined, new ApiRequestError(404))).toBe('hidden');
    expect(tutorGate(undefined, new ApiRequestError(403))).toBe('hidden');
    expect(tutorGate(undefined, new ApiRequestError(500))).toBe('error');
    expect(tutorGate({ enabled: true, hasProfile: true }, new ApiRequestError(404))).toBe('hidden');
  });

  it('offers the way in on the home screen only to the same person', () => {
    expect(showsServicesEntry({ enabled: true, hasProfile: true })).toBe(true);
    expect(showsServicesEntry({ enabled: true, hasProfile: false })).toBe(false);
    expect(showsServicesEntry({ enabled: false, hasProfile: true })).toBe(false);
    expect(showsServicesEntry(undefined)).toBe(false);
  });
});
