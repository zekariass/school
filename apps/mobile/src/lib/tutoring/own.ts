/**
 * Who sees the tutor's own screens (services, time off): only what the API's `GET /tutors/capabilities` says. A country where the
 * tutor marketplace is off, an account without a tutor profile and a 404 all look like a page that does not exist.
 */
import { ApiRequestError } from '@/lib/api-error';

import type { TutorCapabilities } from './types';

export type TutorGate = 'loading' | 'hidden' | 'open' | 'error';

export function tutorGate(capabilities: TutorCapabilities | undefined, error?: unknown): TutorGate {
  if (error instanceof ApiRequestError && (error.status === 404 || error.status === 403)) return 'hidden';
  if (!capabilities) return error ? 'error' : 'loading';
  return capabilities.enabled === true && capabilities.hasProfile === true ? 'open' : 'hidden';
}

/** "My tutoring services" is offered on the home screen only to a tutor who has a profile in a country where the marketplace is on. */
export const showsServicesEntry = (capabilities: TutorCapabilities | undefined): boolean => capabilities?.enabled === true && capabilities.hasProfile === true;
