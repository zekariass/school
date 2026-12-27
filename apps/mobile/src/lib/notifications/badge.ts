/** The largest number the app icon shows; beyond it a count carries no more meaning. */
export const MAX_BADGE = 99;

/**
 * The number on the app icon: the unread count of the inbox as the API reports it, 0 when signed out (the icon of an account
 * nobody is signed in to must not show anything). `null` means leave the icon alone: signed in, but the count is not known yet
 * (the push that arrived may already have set the right number).
 */
export function badgeCountFor(input: { signedIn: boolean; unread: number | undefined }): number | null {
  if (!input.signedIn) return 0;
  const { unread } = input;
  if (typeof unread !== 'number' || !Number.isFinite(unread)) return null;
  return Math.min(MAX_BADGE, Math.max(0, Math.floor(unread)));
}
