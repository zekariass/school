/**
 * Whether this build can use push at all (free of Expo imports, so it can be tested). `app.config.ts` puts the
 * `EAS_PROJECT_ID` of the build into `extra.eas.projectId`, which `getExpoPushTokenAsync({ projectId })` needs; without
 * it the build has no push and the app says so.
 */
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

/** Whether a build with this project id can register for push. */
export function pushAvailable(projectId: string | null | undefined): boolean {
  return typeof projectId === 'string' && UUID.test(projectId);
}
