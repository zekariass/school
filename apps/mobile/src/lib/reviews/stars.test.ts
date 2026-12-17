import { describe, expect, it } from 'vitest';

import { STAR_TARGET_MIN, chooseRating, pickerRowWidth, starStates, starTarget } from './stars';

describe('the star picker', () => {
  it('has five radios and exactly one checked once a rating is chosen', () => {
    const states = starStates(3);
    expect(states.map((state) => state.rating)).toEqual([1, 2, 3, 4, 5]);
    expect(states.filter((state) => state.checked).map((state) => state.rating)).toEqual([3]);
  });

  it('fills the stars up to the chosen one (a shape, not only a colour)', () => {
    expect(starStates(3).map((state) => state.filled)).toEqual([true, true, true, false, false]);
    expect(starStates(5).every((state) => state.filled)).toBe(true);
    expect(starStates(1).map((state) => state.filled)).toEqual([true, false, false, false, false]);
  });

  it('starts with nothing chosen and nothing filled', () => {
    const states = starStates(undefined);
    expect(states.some((state) => state.checked || state.filled)).toBe(false);
  });

  it('treats a value that is not a rating as no choice', () => {
    for (const value of [0, 6, 2.5, Number.NaN]) expect(starStates(value).some((state) => state.checked)).toBe(false);
  });

  it('choosing a star replaces the choice; choosing the chosen one keeps it (a rating is required)', () => {
    expect(chooseRating(undefined, 4)).toBe(4);
    expect(chooseRating(2, 5)).toBe(5);
    expect(chooseRating(3, 3)).toBe(3);
  });

  it('ignores anything that is not a rating', () => {
    expect(chooseRating(3, 7)).toBe(3);
    expect(chooseRating(undefined, 'x')).toBeUndefined();
    expect(chooseRating(2, null)).toBe(2);
  });

  it('keeps every target at least 44 pt, whatever the theme asks', () => {
    expect(STAR_TARGET_MIN).toBe(44);
    expect(starTarget(40)).toBe(44);
    expect(starTarget(44)).toBe(44);
    expect(starTarget(48)).toBe(48);
  });

  it('fits the row of five on the narrowest phone (320 pt) beside the sheet\'s 20 pt margins', () => {
    expect(pickerRowWidth(44, 4)).toBe(236);
    expect(pickerRowWidth(44, 4)).toBeLessThanOrEqual(320 - 2 * 20);
  });
});
