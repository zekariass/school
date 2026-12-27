import Constants from 'expo-constants';
import * as Device from 'expo-device';
import * as Notifications from 'expo-notifications';
import { AndroidImportance, IosAuthorizationStatus } from 'expo-notifications';
import { Platform } from 'react-native';
import { createTranslator } from 'use-intl/core';

import { messages } from '@school/i18n';

import { isUrgentAnnouncementData } from '@/lib/announcements/notifications';
import { api } from '@/lib/api';
import { request, unwrap } from '@/lib/api-error';
import { catalogWithFallback, type MessageTree } from '@/lib/i18n/catalog';
import { getCurrentLocale } from '@/lib/i18n/locale';
import { openConversation } from '@/lib/messaging/live-status';
import { isForOpenConversation } from '@/lib/messaging/notifications';

import { readStoredDevice, storeDevice } from './device';
import { decideRegistration, type PermissionState } from './push-registration';
import { pushAvailable } from './push-config';

/** Android channel id; also the plugin's defaultChannel, so pushes without a channel land here. */
export const DEFAULT_CHANNEL_ID = 'default';

/**
 * Foreground pushes show a banner and go to the notification list, silently (no sound) except while the conversation they are
 * about is on screen. The icon badge is not set here: `useBadgeSync` keeps it equal to the inbox's unread count, which is
 * what the API says, so the number never drifts. Must run before the first notification arrives, so it is set when this
 * module is first imported.
 */
Notifications.setNotificationHandler({
  handleNotification: async (notification) => {
    // A message push has no text (only "New message"); and while that very conversation is on screen the person is reading it:
    // no banner (the API marks its notifications read when it is opened).
    const reading = isForOpenConversation(notification.request.content.data, openConversation.get());
    return {
      shouldShowBanner: !reading,
      shouldShowList: !reading,
      // An urgent or safety announcement is the one push that makes a sound while the app is open.
      shouldPlaySound: isUrgentAnnouncementData(notification.request.content.data),
      shouldSetBadge: false,
    };
  },
});

/** Android channel for URGENT and SAFETY notifications: the API sends them on this id with high priority (heads-up, sound). */
export const URGENT_CHANNEL_ID = 'urgent';

function channelNames(): { general: string; urgent: string } {
  const locale = getCurrentLocale();
  const catalog = catalogWithFallback(locale, messages.en, messages as unknown as Record<string, MessageTree>);
  const t = createTranslator({ locale, messages: catalog as never }) as unknown as (key: string) => string;
  return { general: t('mobile.push.channelDefault'), urgent: t('mobile.push.channelUrgent') };
}

/**
 * Creates the two Android channels. The API names one of them in every push (`default`, or `urgent` for URGENT and SAFETY types)
 * and Expo shows nothing on a channel that does not exist, so both are created at every start of a signed-in app and before
 * the permission is asked (Android 13+ shows no prompt before a channel exists). Safe to repeat: only the name can change
 * afterwards, which keeps the label in the person's language.
 */
export async function ensureAndroidChannel(): Promise<void> {
  if (Platform.OS !== 'android') return;
  const names = channelNames();
  await Notifications.setNotificationChannelAsync(DEFAULT_CHANNEL_ID, {
    name: names.general,
    importance: AndroidImportance.DEFAULT,
  });
  await Notifications.setNotificationChannelAsync(URGENT_CHANNEL_ID, {
    name: names.urgent,
    importance: AndroidImportance.HIGH,
  });
}

function toState(status: Notifications.NotificationPermissionsStatus): PermissionState {
  if (status.granted) return 'granted';
  // iOS: PROVISIONAL / EPHEMERAL also deliver (quietly)
  const ios = status.ios?.status;
  if (ios === IosAuthorizationStatus.PROVISIONAL || ios === IosAuthorizationStatus.EPHEMERAL) {
    return 'granted';
  }
  return status.canAskAgain === false || status.status === 'denied' ? 'denied' : 'undetermined';
}

export async function getPermissionState(): Promise<PermissionState> {
  try {
    return toState(await Notifications.getPermissionsAsync());
  } catch {
    return 'denied';
  }
}

/** Shows the operating system's prompt (only ever called from a tap on our explanation card). */
export async function requestPermission(): Promise<PermissionState> {
  await ensureAndroidChannel(); // Android 13+ shows no prompt before a channel exists
  try {
    return toState(await Notifications.requestPermissionsAsync());
  } catch {
    return 'denied';
  }
}

/** The EAS project id of this build (`EAS_PROJECT_ID` at build time, see `app.config.ts`), if any. */
export function easProjectId(): string | undefined {
  const extra = Constants.expoConfig?.extra as { eas?: { projectId?: string } } | undefined;
  return extra?.eas?.projectId ?? Constants.easConfig?.projectId ?? undefined;
}

/** Whether this build can register for push at all; when not, nothing may promise notifications. */
export function isPushAvailable(): boolean {
  return pushAvailable(easProjectId());
}

export type RegisterOutcome = 'registered' | 'skipped' | 'failed';

/**
 * Registers this device with the API for the current session. Run whenever the user is signed in
 * with permission granted: after sign-in, after the permission is granted, and when the push token
 * changes. The API upserts by token and binds the device to the session that calls it, so calling
 * again after every sign-in is what keeps pushes flowing to the new session.
 *
 * EAS is not linked yet (no project id): then nothing is registered and nothing is shown to the
 * user; development builds log why.
 */
export async function registerForPush(): Promise<RegisterOutcome> {
  const permission = await getPermissionState();
  const projectId = easProjectId();
  const decision = decideRegistration({ permission, projectId, platform: Platform.OS });
  if (decision.action === 'skip') {
    if (__DEV__) console.log(`[push] not registering: ${decision.reason}`);
    return 'skipped';
  }
  try {
    await ensureAndroidChannel();
    const { data: token } = await Notifications.getExpoPushTokenAsync({ projectId });
    const device = await request(async () =>
      unwrap(
        await api.POST('/api/v1/me/push-devices', {
          body: {
            platform: decision.platform,
            provider: 'EXPO',
            token,
            appVersion: Constants.expoConfig?.version,
            deviceModel: Device.modelName ?? undefined,
            locale: getCurrentLocale(),
          },
        }),
      ),
    );
    await storeDevice({ id: device.id, token });
    return 'registered';
  } catch (error) {
    if (__DEV__) console.warn('[push] registration failed', error);
    return 'failed';
  }
}

export { readStoredDevice };
