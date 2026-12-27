import * as Notifications from 'expo-notifications';
import { router } from 'expo-router';
import { useQueryClient } from '@tanstack/react-query';
import { useCallback, useEffect, useRef, useState } from 'react';
import { AppState } from 'react-native';

import { kv } from '@/lib/storage';
import { homeRouteFor, type Role } from '@/lib/session/roles';

import { badgeCountFor } from './badge';
import { PUSH_PROMPT_DISMISSED_KEY } from './device';
import { unreadCountKey } from './keys';
import { ensureAndroidChannel, getPermissionState, isPushAvailable, registerForPush, requestPermission } from './push';
import type { PermissionState } from './push-registration';
import { useInboxActions, useUnreadCount } from './queries';
import { decideTap } from './tap';

/** The OS permission state; re-read when the app returns to the foreground (the user may have used Settings). */
export function usePushPermission() {
  const [permission, setPermission] = useState<PermissionState | null>(null);

  const refresh = useCallback(() => getPermissionState().then(setPermission), []);

  useEffect(() => {
    let current = true;
    void getPermissionState().then((state) => current && setPermission(state));
    const subscription = AppState.addEventListener('change', (state) => {
      if (state === 'active') void refresh();
    });
    return () => {
      current = false;
      subscription.remove();
    };
  }, [refresh]);

  /** Shows the OS prompt (call from a tap), then registers the device if it was allowed. */
  const ask = useCallback(async () => {
    const result = await requestPermission();
    setPermission(result);
    if (result === 'granted') void registerForPush();
    return result;
  }, []);

  // fixed for the life of a build: the EAS project id is part of the app's configuration
  return { permission, refresh, ask, available: isPushAvailable() };
}

/** Whether the person dismissed the explanation card (a preference, not a credential). */
export function usePushPromptDismissed() {
  const [dismissed, setDismissed] = useState(true); // hidden until we know
  useEffect(() => {
    kv.getItem(PUSH_PROMPT_DISMISSED_KEY)
      .then((value) => setDismissed(value === '1'))
      .catch(() => setDismissed(false));
  }, []);
  const dismiss = useCallback(() => {
    setDismissed(true);
    kv.setItem(PUSH_PROMPT_DISMISSED_KEY, '1').catch(() => undefined);
  }, []);
  return { dismissed, dismiss };
}

/**
 * Keeps the number on the app icon equal to the inbox's unread count (the API's number, so the badge never drifts from the bell):
 * set whenever the count changes, again when the app comes back to the foreground (a push may have changed it), and cleared at
 * sign-out. The push itself also carries the count for the icon while the app is closed. Without the permission iOS ignores it.
 */
export function useBadgeSync(enabled: boolean): void {
  const client = useQueryClient();
  const unread = useUnreadCount().data;
  const wasEnabled = useRef(false);

  useEffect(() => {
    // not signed in at launch (the session may still be loading): leave the icon alone; clear it only when a sign-out happens
    if (!enabled && !wasEnabled.current) return;
    wasEnabled.current = enabled;
    const count = badgeCountFor({ signedIn: enabled, unread });
    if (count !== null) void Notifications.setBadgeCountAsync(count).catch(() => undefined);
  }, [enabled, unread]);

  useEffect(() => {
    if (!enabled) return;
    const subscription = AppState.addEventListener('change', (state) => {
      if (state === 'active') void client.invalidateQueries({ queryKey: unreadCountKey });
    });
    return () => subscription.remove();
  }, [enabled, client]);
}

/**
 * Push plumbing for a signed-in session: creates the Android channels, registers the device (when allowed), registers again when
 * the push token changes, keeps the icon badge, and opens the right screen when a notification is tapped, whether the tap
 * launched the app (cold start), came while it was in the background or while it was open: `useLastNotificationResponse` reports
 * all three, `decideTap` waits for the session and its role instead of using the tap up, and the response is cleared once handled.
 */
export function usePushRuntime(enabled: boolean, activeRole: Role | null): void {
  const { markRead } = useInboxActions();
  const handled = useRef<string | null>(null);
  useBadgeSync(enabled);

  useEffect(() => {
    if (!enabled) return;
    void ensureAndroidChannel().catch(() => undefined);
    void registerForPush();
    const subscription = Notifications.addPushTokenListener(() => void registerForPush());
    return () => subscription.remove();
  }, [enabled]);

  const response = Notifications.useLastNotificationResponse();
  useEffect(() => {
    const decision = decideTap({
      enabled,
      homeRoute: activeRole ? homeRouteFor(activeRole) : null,
      response: response
        ? {
            actionIdentifier: response.actionIdentifier,
            identifier: response.notification.request.identifier,
            date: response.notification.date,
            data: response.notification.request.content.data,
          }
        : response,
      handledKey: handled.current,
      defaultActionIdentifier: Notifications.DEFAULT_ACTION_IDENTIFIER,
    });
    if (decision.action !== 'open') return;
    handled.current = decision.key;
    if (decision.notificationId) markRead.mutate(decision.notificationId);
    const target = decision.route;
    if (target) {
      const go = () => router.navigate(target as Parameters<typeof router.navigate>[0]);
      try {
        go();
      } catch {
        // cold start from a tap: the navigator may not be mounted yet
        setTimeout(go, 500);
      }
    }
    // the tap is used up: a remount of this hook must not open it again
    Notifications.clearLastNotificationResponse();
    // eslint-disable-next-line react-hooks/exhaustive-deps -- handle each response once
  }, [enabled, response, activeRole]);
}
