import type { ConfigContext, ExpoConfig } from 'expo/config';

/**
 * Extends `app.json`.
 *
 * Push: `EAS_PROJECT_ID` (the project on expo.dev) becomes `extra.eas.projectId`, and `GOOGLE_SERVICES_JSON` (a file
 * environment variable on EAS, so the file never enters the repository) becomes `android.googleServicesFile`; see the README.
 * Android needs it for push (FCM v1); iOS needs the APNs key uploaded to EAS instead (`eas credentials`).
 *
 * Invitation links (`https://{host}/{language}/invite/{token}`) open the installed
 * app when `SCHOOL_UNIVERSAL_LINK_HOST` names the web host that serves them (the host of
 * `SCHOOL_GUARDIANS_INVITE_BASE_URL` on the backend). It is opt-in because associated domains need a paid
 * Apple developer team and the host must serve `apple-app-site-association` and `assetlinks.json`
 * (the web serves both from `SCHOOL_WEB_IOS_APP_IDS` and `SCHOOL_WEB_ANDROID_*`: `apps/web/lib/server/app-links.ts`). Without it, the app still opens `school://invite/{token}` and the web page works for
 * everyone else.
 */
// Expo's config loader does not resolve imports of other TypeScript files, so this logic lives here
// (tested by `src/lib/notifications/push-config.test.ts`).
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

export default ({ config }: ConfigContext): ExpoConfig => {
  const host = process.env.SCHOOL_UNIVERSAL_LINK_HOST?.trim();
  // a typo must not look like a project, so anything but a UUID counts as missing
  const easProjectId = process.env.EAS_PROJECT_ID?.trim();
  const projectId = easProjectId && UUID.test(easProjectId) ? easProjectId : null;
  const googleServicesFile = process.env.GOOGLE_SERVICES_JSON?.trim();
  const base = config as ExpoConfig;
  const withPush: ExpoConfig = {
    ...base,
    extra: { ...base.extra, ...(projectId ? { eas: { ...(base.extra?.eas as object | undefined), projectId } } : {}) },
    android: { ...base.android, ...(googleServicesFile ? { googleServicesFile } : {}) },
  };
  if (!host) return withPush;
  return {
    ...withPush,
    ios: { ...withPush.ios, associatedDomains: [`applinks:${host}`] },
    android: {
      ...withPush.android,
      intentFilters: [
        {
          action: 'VIEW',
          autoVerify: true,
          // Any language segment: the web serves the page under each language the apps ship (`@school/i18n`), and
          // `+native-intent` only accepts a path that really is an invitation link.
          data: [{ scheme: 'https', host, pathPattern: '/.*/invite/.*' }],
          category: ['BROWSABLE', 'DEFAULT'],
        },
      ],
    },
  };
};
