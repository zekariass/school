import type { MediaVariantName } from "@/lib/media/url-cache";

/**
 * "Data saver" (M14b): a device preference for slow or expensive connections. Pure rules; the provider and the
 * components that apply them are `components/data-saver.tsx`, `components/media/media-image.tsx`, `i18n/navigation.ts`
 * and the polling hooks. The preference is one plain boolean in `localStorage`: no personal data.
 *
 * What it changes when on:
 *  - lists load THUMB only (a SMALL request becomes THUMB);
 *  - a viewer (a MEDIUM request) opens SMALL, with a "Load full quality" button that loads MEDIUM for that picture;
 *  - nothing plays by itself (the app has no autoplay: the camera of the class-code sign-in starts on a button press);
 *  - links are not prefetched (`prefetch={false}`);
 *  - polling intervals are doubled.
 *
 * Where the default comes from: the person's own choice wins; with none, the browser's own request to save data
 * (`Save-Data` client hint, which the browser exposes as `navigator.connection.saveData`, and the
 * `prefers-reduced-data` media feature) turns it on.
 */

export const DATA_SAVER_STORAGE_KEY = "school.dataSaver";

/** What the browser says about data use. `null` = it does not say. */
export interface DataSaverHints {
  /** `navigator.connection.saveData` (the `Save-Data: on` request header, as the browser applies it). */
  saveData: boolean | null;
  /** `matchMedia("(prefers-reduced-data: reduce)")`. */
  prefersReducedData: boolean | null;
}

export const NO_HINTS: DataSaverHints = { saveData: null, prefersReducedData: null };

/** The saved choice: "1" on, "0" off, anything else (nothing saved, a damaged value) = no choice yet. */
export function parseStoredChoice(raw: string | null | undefined): boolean | null {
  if (raw === "1") return true;
  if (raw === "0") return false;
  return null;
}

export function serializeChoice(on: boolean): "1" | "0" {
  return on ? "1" : "0";
}

/** True when the browser asks to save data. */
export function hintsAskToSave(hints: DataSaverHints): boolean {
  return hints.saveData === true || hints.prefersReducedData === true;
}

/** The person's own choice wins; without one, the browser's request decides. */
export function resolveDataSaver(input: { stored: string | null | undefined; hints: DataSaverHints }): boolean {
  return parseStoredChoice(input.stored) ?? hintsAskToSave(input.hints);
}

/** The variant to fetch for a picture a screen asked for in `requested`. */
export function imageVariant(input: { requested: MediaVariantName; saver: boolean; fullQuality?: boolean }): MediaVariantName {
  if (!input.saver) return input.requested;
  switch (input.requested) {
    case "THUMB":
      return "THUMB";
    case "SMALL":
      return "THUMB";
    case "MEDIUM":
      return input.fullQuality ? "MEDIUM" : "SMALL";
    default:
      return input.requested;
  }
}

/** True when a picture was lowered and the person may ask for the full one. */
export function offersFullQuality(input: { requested: MediaVariantName; saver: boolean; fullQuality?: boolean }): boolean {
  return input.saver && input.requested === "MEDIUM" && !input.fullQuality;
}

/** A polling interval under the preference: doubled. `false` (no polling) and `undefined` stay as they are. */
export function scaleInterval<T extends number | false | undefined>(interval: T, saver: boolean): T | number {
  if (!saver || typeof interval !== "number") return interval;
  return interval * 2;
}

/** The `prefetch` prop for a link: `false` under the preference (and before it is known), else the framework's default. */
export function linkPrefetch(input: { saver: boolean; ready: boolean }): false | undefined {
  return input.saver || !input.ready ? false : undefined;
}
