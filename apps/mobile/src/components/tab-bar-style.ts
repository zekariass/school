import type { SemanticColors } from '@school/design-tokens';

/**
 * Look of the bottom tab bar, shared by the guardian, teacher and student layouts: surface bar with a hairline top
 * border, the active tab in the brand text colour (soft indicator pill on Android), everything else muted, and a red
 * badge for unread messages. Pure, so it can be tested without React Native.
 */
export function tabBarStyle(colors: SemanticColors, labelFontFamily: string | undefined) {
  return {
    tintColor: colors.brand,
    backgroundColor: colors.card,
    shadowColor: colors.border,
    indicatorColor: colors.accent,
    rippleColor: colors.accent,
    iconColor: { default: colors.mutedForeground, selected: colors.brand },
    badgeBackgroundColor: colors.destructive,
    badgeTextColor: colors.destructiveForeground,
    labelStyle: {
      default: { color: colors.mutedForeground, fontFamily: labelFontFamily, fontSize: 11 },
      selected: { color: colors.brand, fontFamily: labelFontFamily, fontSize: 11 },
    },
  } as const;
}
