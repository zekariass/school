import { View, type ViewProps } from 'react-native';

import { useAppTheme } from '@/lib/theme/theme-provider';

/** A flat surface: the card fill, a hairline border and radius 8 (no shadow). Grouped lists put inset hairline dividers between rows. */
export function Card({ style, ...props }: ViewProps) {
  const { colors, radiusRoles, borderWidths, spacing } = useAppTheme();
  return (
    <View
      {...props}
      style={[
        {
          backgroundColor: colors.card,
          borderRadius: radiusRoles.card,
          padding: spacing[4],
          gap: spacing[3],
          borderWidth: borderWidths.hairline,
          borderColor: colors.border,
        },
        style,
      ]}
    />
  );
}
