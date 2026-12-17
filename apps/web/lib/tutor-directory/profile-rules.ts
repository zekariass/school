/**
 * Small pure rules of the public profile page (what the screen shows or folds), kept apart so they are tested.
 */
import type { ProfileService } from "@/lib/tutoring/types";

/** A bio longer than this many characters, or with more lines than `BIO_PREVIEW_LINES`, is folded behind "Read more". */
export const BIO_PREVIEW_CHARS = 360;
/** The lines of a folded bio (the page clamps to the same number). */
export const BIO_PREVIEW_LINES = 6;

/**
 * Whether the bio needs a "Read more" button. A guess from the text, because the page cannot measure on the server: a long text,
 * or one with many line breaks, is folded; a short one is shown whole with no button.
 */
export function bioNeedsFold(bio: string | undefined): boolean {
  if (!bio) return false;
  return bio.length > BIO_PREVIEW_CHARS || bio.split(/\r?\n/).length > BIO_PREVIEW_LINES;
}

/**
 * Whether the profile has a "Places" section: the tutor lists a place, or teaches in person or at a home (a stated setting or
 * an active HOME service). A tutor who teaches only online has no places to list, and "No places listed" would only confuse.
 */
export function showsPlaces(input: { locations: readonly unknown[] | undefined; teachesInPerson: boolean | undefined; services: readonly Pick<ProfileService, "deliveryMode">[] | undefined }): boolean {
  if ((input.locations ?? []).length > 0) return true;
  return input.teachesInPerson === true || (input.services ?? []).some((service) => service.deliveryMode === "HOME");
}
