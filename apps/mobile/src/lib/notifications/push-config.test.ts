import { afterEach, describe, expect, it, vi } from 'vitest';

import appConfig from '../../../app.config';
import { pushAvailable } from './push-config';

const ID = '3f2b8c1e-5d4a-4e0b-9a7c-1b2d3e4f5a6b';

function build(env: Record<string, string>) {
  vi.stubEnv('EAS_PROJECT_ID', env.EAS_PROJECT_ID ?? '');
  vi.stubEnv('GOOGLE_SERVICES_JSON', env.GOOGLE_SERVICES_JSON ?? '');
  return appConfig({ config: { name: 'School', slug: 'school' } } as never);
}

afterEach(() => vi.unstubAllEnvs());

describe('app.config push values', () => {
  it('puts a trimmed UUID into extra.eas.projectId', () => {
    expect(build({ EAS_PROJECT_ID: `  ${ID}\n` }).extra?.eas).toEqual({ projectId: ID });
  });
  it('leaves it out when missing, blank or not a UUID (a typo must not look like a project)', () => {
    for (const value of ['', 'my-project', ID.slice(1)]) {
      expect(build({ EAS_PROJECT_ID: value }).extra?.eas).toBeUndefined();
    }
  });
  it('takes google-services.json from the environment', () => {
    expect(build({ GOOGLE_SERVICES_JSON: '/tmp/eas/google-services.json' }).android?.googleServicesFile).toBe(
      '/tmp/eas/google-services.json',
    );
    expect(build({ GOOGLE_SERVICES_JSON: '  ' }).android?.googleServicesFile).toBeUndefined();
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
