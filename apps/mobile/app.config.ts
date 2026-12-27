import type { ConfigContext, ExpoConfig } from 'expo/config';

import { easProjectIdFrom, googleServicesFileFrom } from './src/lib/notifications/push-config';

/**
 * Extends `app.json`.
 *
 * Push: `EAS_PROJECT_ID` (the project on expo.dev) becomes `extra.eas.projectId`, and `GOOGLE_SERVICES_JSON` (a file
 * environment variable on EAS) becomes `android.googleServicesFile`; see `src/lib/notifications/push-config.ts` and the README.
 *
 * Invitation links (`https://{host}/{language}/invite/{token}`) open the installed
 * app when `SCHOOL_UNIVERSAL_LINK_HOST` names the web host that serves them (the host of
 * `SCHOOL_GUARDIANS_INVITE_BASE_URL` on the backend). It is opt-in because associated domains need a paid
 * Apple developer team and the host must serve `apple-app-site-association` and `assetlinks.json`
 * (see the README). Without it, the app still opens `school://invite/{token}` and the web page works for
 * everyone else.
 */
export default ({ config }: ConfigContext): ExpoConfig => {
  const host = process.env.SCHOOL_UNIVERSAL_LINK_HOST?.trim();
  const projectId = easProjectIdFrom(process.env);
  const googleServicesFile = googleServicesFileFrom(process.env);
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
