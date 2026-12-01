/**
 * "Data saver" (M14c): one plain on/off preference that makes the phone ask for less on a slow or expensive connection. Pure
 * rules only (no React Native), so the whole table is tested; the screens read them through `usePreferences().dataSaver` and
 * `lib/data-saver/state.ts`. The preference holds no personal data and is stored with the other device preferences.
 *
 * What "on" means:
 * - lists and avatars use the THUMB rendition only, a viewer opens SMALL until "Load full quality" is tapped (then MEDIUM);
 * - nothing plays or advances by itself (story photos wait for a tap);
 * - background polling runs at half the speed (every interval doubled);
 * - nothing is fetched ahead of what is on screen (neighbouring calendar ranges, off-screen list rows).
 * Children's photos keep `cachePolicy="memory"` in every mode: the data saver never writes a picture to disk.
 */

export type ImageVariant = 'THUMB' | 'SMALL' | 'MEDIUM';

/** kv-store key of the saved choice ('1' on, '0' off; absent until the person chooses). */
export const DATA_SAVER_STORAGE_KEY = 'school.dataSaver';

export function parseDataSaver(saved: string | null | undefined): boolean | null {
  if (saved === '1') return true;
  if (saved === '0') return false;
  return null;
}

export function serializeDataSaver(on: boolean): '1' | '0' {
  return on ? '1' : '0';
}

/**
 * The first value: the saved choice, else the operating system's low-data mode when the app can read it, else off.
 * Expo SDK 58 (`expo-network`) exposes no low-data / data-saver flag, so `osLowData` is undefined today and the default is off;
 * the parameter is the place to wire it in when the platform offers one.
 */
export function initialDataSaver(saved: boolean | null, osLowData?: boolean): boolean {
  return saved ?? osLowData ?? false;
}

/**
 * The rendition to ask for. `requested` is what the screen wants without the data saver (the lists ask THUMB or SMALL, the
 * viewers MEDIUM). Data saver on: THUMB for everything in a list, SMALL in a viewer, MEDIUM only after "Load full quality".
 */
export function effectiveVariant(requested: ImageVariant, options: { dataSaver: boolean; fullQuality?: boolean }): ImageVariant {
  if (!options.dataSaver) return requested;
  if (requested !== 'MEDIUM') return 'THUMB';
  return options.fullQuality ? 'MEDIUM' : 'SMALL';
}

/** The "Load full quality" button is offered in a viewer exactly when the data saver is holding a picture back. */
export function offersFullQuality(options: { dataSaver: boolean; fullQuality: boolean }): boolean {
  return options.dataSaver && !options.fullQuality;
}

/** A background refetch interval: doubled with the data saver, `false` (no polling) stays `false`. */
export function scaledInterval(intervalMs: number | false, dataSaver: boolean): number | false {
  if (intervalMs === false) return false;
  return dataSaver ? intervalMs * 2 : intervalMs;
}

/** Whether anything may start or advance by itself (story photos). */
export function autoplayAllowed(dataSaver: boolean): boolean {
  return !dataSaver;
}

/** Whether data for what is not on screen yet (the neighbouring calendar ranges) may be fetched ahead of time. */
export function prefetchAllowed(dataSaver: boolean): boolean {
  return !dataSaver;
}

/**
 * How many screens of rows a long list keeps rendered (and so loads pictures for) around the visible ones: FlatList `windowSize`.
 * `normal` is what the list uses without the data saver (React Native's default is 21); with it, at most one screen each way.
 */
export function listWindowSize(dataSaver: boolean, normal = 21): number {
  return dataSaver ? Math.min(3, normal) : normal;
}

/** Rows rendered per batch while scrolling (`maxToRenderPerBatch`); smaller with the data saver so fewer pictures start at once. */
export function listBatchSize(dataSaver: boolean, normal = 10): number {
  return dataSaver ? Math.min(4, normal) : normal;
}
