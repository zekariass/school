/**
 * What `app.config.ts` takes from the environment for push (kept here, free of Expo imports, so it can be tested).
 *
 * - `EAS_PROJECT_ID`: the id of the project on expo.dev (`npx eas-cli init` prints it). Becomes `extra.eas.projectId`,
 *   which `getExpoPushTokenAsync({ projectId })` needs. Without it the build has no push (the app says so).
 * - `GOOGLE_SERVICES_JSON`: path of the Firebase `google-services.json` of the Android app. On EAS it is a *file*
 *   environment variable (the value is the path of the downloaded file), so the file itself never enters the repository.
 *   Android needs it for push (FCM v1); iOS needs the APNs key uploaded to EAS instead (`eas credentials`).
 */
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

type Env = Record<string, string | undefined>;

/** The EAS project id from the environment, or null when it is missing or not a UUID (a typo must not look like a project). */
export function easProjectIdFrom(env: Env): string | null {
  const value = env.EAS_PROJECT_ID?.trim();
  return value && UUID.test(value) ? value : null;
}

/** The path of `google-services.json` from the environment, or null. */
export function googleServicesFileFrom(env: Env): string | null {
  const value = env.GOOGLE_SERVICES_JSON?.trim();
  return value ? value : null;
}

/** Whether a build with this project id can register for push. */
export function pushAvailable(projectId: string | null | undefined): boolean {
  return typeof projectId === 'string' && UUID.test(projectId);
}
