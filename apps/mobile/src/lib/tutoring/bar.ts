/**
 * What the bar at the bottom of a tutor's profile offers: `online` (book a lesson, message), `home` (request a home lesson,
 * message), `both` (book, and "More options" for the home request and the message), `message` (the tutor offers nothing to book
 * but this person may message) or `none` (no bar). Pure, from facts the API already sent.
 */
export type BarLayout = 'online' | 'home' | 'both' | 'message' | 'none';

export function barLayout({ online, home, canMessage }: { online: boolean; home: boolean; canMessage: boolean }): BarLayout {
  if (online && home) return 'both';
  if (online) return 'online';
  if (home) return 'home';
  return canMessage ? 'message' : 'none';
}
