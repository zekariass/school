import { createContext, useContext, useEffect, useMemo, type ReactNode } from 'react';
import { Appearance, Platform, useColorScheme } from 'react-native';

import { borderWidths, colors, controlHeights, minTouchTarget, radii, radiusRoles, shadows, spacing, type SemanticColors } from '@school/design-tokens';

import { usePreferences } from '@/lib/preferences/preferences-provider';
import { resolveScheme, type ThemePreference } from '@/lib/theme/preference';
import { textStyleFor, type TextStyleSpec, type TextVariant } from '@/lib/theme/typography';

export interface AppTheme {
  scheme: 'light' | 'dark';
  colors: SemanticColors;
  radii: typeof radii;
  /** The corner radius by role: tag 4, control 6, card 8, sheet 12. */
  radiusRoles: typeof radiusRoles;
  /** Control heights: primary 56, default 48 (Medium), dense 40. */
  controlHeights: typeof controlHeights;
  /** Border widths: hairline 1, control 1.5, focus 2. */
  borderWidths: typeof borderWidths;
  spacing: typeof spacing;
  minTouchTarget: number;
  /** CSS box-shadow of raised surfaces (RN supports `boxShadow` strings); undefined while the look is flat. */
  cardShadow: string | undefined;
  text: (variant: TextVariant) => TextStyleSpec;
  preference: ThemePreference;
  setPreference: (preference: ThemePreference) => void;
}

const ThemeContext = createContext<AppTheme | null>(null);

const PLATFORM = Platform.OS === 'ios' ? 'ios' : 'android';

export function AppThemeProvider({ children }: { children: ReactNode }) {
  const { themePreference, setThemePreference, locale } = usePreferences();
  const systemScheme = useColorScheme();

  // Make native chrome (alerts, keyboards, native tab bar) follow the in-app choice.
  useEffect(() => {
    Appearance.setColorScheme(themePreference === 'system' ? 'unspecified' : themePreference);
  }, [themePreference]);

  const scheme = resolveScheme(themePreference, systemScheme);

  const theme = useMemo<AppTheme>(
    () => ({
      scheme,
      colors: colors[scheme],
      radii,
      radiusRoles,
      controlHeights,
      borderWidths,
      spacing,
      minTouchTarget,
      cardShadow: shadows.card === 'none' ? undefined : shadows.card,
      text: (variant) => textStyleFor(variant, locale, PLATFORM),
      preference: themePreference,
      setPreference: setThemePreference,
    }),
    [scheme, locale, themePreference, setThemePreference],
  );

  return <ThemeContext.Provider value={theme}>{children}</ThemeContext.Provider>;
}

export function useAppTheme(): AppTheme {
  const theme = useContext(ThemeContext);
  if (!theme) throw new Error('useAppTheme must be used inside <AppThemeProvider>');
  return theme;
}
