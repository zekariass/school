import { describe, expect, it } from 'vitest';

import { easProjectIdFrom, googleServicesFileFrom, pushAvailable } from './push-config';

const ID = '3f2b8c1e-5d4a-4e0b-9a7c-1b2d3e4f5a6b';

describe('easProjectIdFrom', () => {
  it('reads a UUID and trims it', () => {
    expect(easProjectIdFrom({ EAS_PROJECT_ID: ID })).toBe(ID);
    expect(easProjectIdFrom({ EAS_PROJECT_ID: `  ${ID}\n` })).toBe(ID);
  });
  it('is null when missing, blank or not a UUID (a typo must not look like a project)', () => {
    expect(easProjectIdFrom({})).toBeNull();
    expect(easProjectIdFrom({ EAS_PROJECT_ID: '' })).toBeNull();
    expect(easProjectIdFrom({ EAS_PROJECT_ID: 'my-project' })).toBeNull();
    expect(easProjectIdFrom({ EAS_PROJECT_ID: ID.slice(1) })).toBeNull();
  });
});

describe('googleServicesFileFrom', () => {
  it('is the path when set and null otherwise', () => {
    expect(googleServicesFileFrom({ GOOGLE_SERVICES_JSON: '/tmp/eas/google-services.json' })).toBe('/tmp/eas/google-services.json');
    expect(googleServicesFileFrom({ GOOGLE_SERVICES_JSON: '  ' })).toBeNull();
    expect(googleServicesFileFrom({})).toBeNull();
  });
});

describe('pushAvailable', () => {
  it('needs a real project id', () => {
    expect(pushAvailable(ID)).toBe(true);
    expect(pushAvailable(undefined)).toBe(false);
    expect(pushAvailable(null)).toBe(false);
    expect(pushAvailable('')).toBe(false);
    expect(pushAvailable('abc')).toBe(false);
  });
});
