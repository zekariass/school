import { describe, expect, it } from 'vitest';

import { colors } from '@school/design-tokens';

import { tabBarStyle } from './tab-bar-style';

describe('tabBarStyle', () => {
  for (const scheme of ['light', 'dark'] as const) {
    const c = colors[scheme];
    const style = tabBarStyle(c, 'Font');

    it(`uses the brand colour for the active tab in ${scheme}`, () => {
      expect(style.tintColor).toBe(c.primary);
      expect(style.iconColor.selected).toBe(c.primary);
      expect(style.labelStyle.selected.color).toBe(c.primary);
      expect(style.indicatorColor).toBe(c.accent);
    });

    it(`mutes the inactive tabs in ${scheme}`, () => {
      expect(style.iconColor.default).toBe(c.mutedForeground);
      expect(style.labelStyle.default.color).toBe(c.mutedForeground);
    });

    it(`draws the badge in the destructive colour in ${scheme}`, () => {
      expect(style.badgeBackgroundColor).toBe(c.destructive);
      expect(style.badgeTextColor).toBe(c.destructiveForeground);
    });
  }

  it('keeps the label size equal for selected and default so the bar does not jump', () => {
    const style = tabBarStyle(colors.light, undefined);
    expect(style.labelStyle.selected.fontSize).toBe(style.labelStyle.default.fontSize);
  });
});
