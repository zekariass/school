import { createApiClient, withStepUp } from '@school/api-client';

import { authFetch, getValidAccessToken } from '@/lib/auth/session-auth';
import { currentStepUpPrompt } from '@/lib/auth/step-up';
import { API_BASE_URL, authApi } from '@/lib/http';
import { getCurrentLocale } from '@/lib/i18n/locale';

export { API_BASE_URL, authApi };

/**
 * The authenticated client. The access token is renewed ahead of expiry and on a 401
 * (single-flight, one retry); see `lib/auth/session-auth.ts`. Auth endpoints that need no
 * token use `authApi`. A refusal that asks for the second factor (U-51) opens the step-up
 * prompt and the request is sent once more (`lib/auth/step-up.ts`).
 */
export const api = createApiClient({
  baseUrl: API_BASE_URL,
  getAccessToken: getValidAccessToken,
  getLocale: getCurrentLocale,
  fetch: withStepUp(authFetch, currentStepUpPrompt),
});
