/**
 * The space between a screen's content and the left and right edges of the phone, in points. It was 20 (`spacing[5]`), then 12
 * (40% less) and is now 11 (another 10% off, 10.8 rounded to a whole point) so lists, cards and forms get more room on a small phone. Screens, list content, bands that bleed to the edge and bars
 * that line up with the content all use this one value; the inner padding of cards, banners and sheets is not a screen edge and
 * keeps the spacing scale.
 */
export const SCREEN_INSET = 11;
