import { Children, type ReactNode } from 'react';
import { View } from 'react-native';

import { useAppTheme } from '@/lib/theme/theme-provider';

/** Rows in one framed surface (the card fill, a hairline, radius 8) with a hairline between them: lines, instalments and totals of an invoice or a receipt. */
export function DividedFrame({ children }: { children: ReactNode }) {
  const { colors, radiusRoles, borderWidths } = useAppTheme();
  const rows = Children.toArray(children);
  return (
    <View style={{ backgroundColor: colors.card, borderRadius: radiusRoles.card, borderWidth: borderWidths.hairline, borderColor: colors.border, overflow: 'hidden' }}>
      {rows.map((row, index) => (
        <View key={index} style={index > 0 ? { borderTopWidth: borderWidths.hairline, borderTopColor: colors.border } : undefined}>
          {row}
        </View>
      ))}
    </View>
  );
}
