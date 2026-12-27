import { notificationIdFromData, pathFromNotificationData, routeForPath } from './routes';

/** The part of a tapped notification this decision needs (a `NotificationResponse`, flattened). */
export interface TapResponse {
  /** `Notifications.DEFAULT_ACTION_IDENTIFIER` when the person tapped the notification itself. */
  actionIdentifier: string;
  identifier: string;
  date: number;
  data: unknown;
}

export type TapDecision =
  /** Nothing to do: no tap, another action (such as a dismiss), or this very tap was handled already. */
  | { action: 'ignore' }
  /** A tap that cannot be followed yet (signed out, or the role is not known): keep it and decide again. */
  | { action: 'wait' }
  /** Mark the notification read (when it names one) and go to `route` (null: it points nowhere this app opens). */
  | { action: 'open'; key: string; notificationId: string | null; route: string | null };

/**
 * What a tap on a push notification does, the same for the three ways a tap arrives: the app was closed (cold start: the response
 * is there once the app is up), in the background, or open. The routes of many notifications depend on the person's role, so a
 * tap that arrives before the session and its role are known waits instead of being used up: a cold start from a tap must still
 * open the right screen once the account is ready.
 */
export function decideTap(input: {
  enabled: boolean;
  homeRoute: string | null;
  response: TapResponse | null | undefined;
  handledKey: string | null;
  defaultActionIdentifier: string;
}): TapDecision {
  const { response } = input;
  if (!response) return { action: 'ignore' };
  if (response.actionIdentifier !== input.defaultActionIdentifier) return { action: 'ignore' };
  const key = `${response.identifier}:${response.date}`;
  if (input.handledKey === key) return { action: 'ignore' };
  if (!input.enabled || !input.homeRoute) return { action: 'wait' };
  return {
    action: 'open',
    key,
    notificationId: notificationIdFromData(response.data),
    route: routeForPath(pathFromNotificationData(response.data), input.homeRoute, response.data),
  };
}
