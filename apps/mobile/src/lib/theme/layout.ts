/**
 * The space between a screen's content and the left and right edges of the phone, in points. It was 20 (`spacing[5]`), then 12,
 * then 11, and is 12 again in the new look (the design: content 369 pt wide on a 393 pt phone). Screens, list content, bands that
 * bleed to the edge and bars that line up with the content all use this one value; the inner padding of cards, banners and sheets
 * is not a screen edge and keeps the spacing scale.
 */
export const SCREEN_INSET = 12;

/** The round "+" button: its size, its distance from the corner, and the room a list leaves so it never covers the last row. */
export const FAB_SIZE = 56;
export const FAB_MARGIN = 16;
export const FAB_CLEARANCE = FAB_SIZE + FAB_MARGIN * 2;

/** The band of muted surface between two posts of a feed. */
export const FEED_BAND = 8;
