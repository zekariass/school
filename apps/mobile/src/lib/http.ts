import Constants from 'expo-constants';

import { createApiClient } from '@school/api-client';

import { resolveApiBaseUrl } from '@/lib/api-url';
import { getCurrentLocale } from '@/lib/i18n/locale';
import { requestTimeoutMs } from '@/lib/request-timeout';

export const API_BASE_URL = resolveApiBaseUrl({
  envUrl: process.env.EXPO_PUBLIC_API_URL,
  hostUri: Constants.expoConfig?.hostUri,
  isDev: __DEV__,
});

/** fetch with a timeout (`requestTimeoutMs`), so an unreachable host fails instead of hanging the UI. */
export const fetchWithTimeout: typeof fetch = async (input, init) => {
  const controller = new AbortController();
  const method = init?.method ?? (input instanceof Request ? input.method : undefined);
  const url = input instanceof Request ? input.url : String(input);
  const timer = setTimeout(() => controller.abort(), requestTimeoutMs(method, url));
  try {
    return await fetch(input, { ...init, signal: init?.signal ?? controller.signal });
  } finally {
    clearTimeout(timer);
  }
};

/**
 * Client for the unauthenticated auth endpoints (OTP request/verify, refresh, logout).
 * It never attaches an access token and never refreshes, so the refresh call itself
 * cannot recurse into the refresh logic.
 */
export const authApi = createApiClient({
  baseUrl: API_BASE_URL,
  getLocale: getCurrentLocale,
  fetch: fetchWithTimeout,
});
