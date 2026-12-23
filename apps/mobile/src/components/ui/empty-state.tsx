import { SymbolView, type SymbolViewProps } from 'expo-symbols';
import type { ReactNode } from 'react';
import { View } from 'react-native';

import { useAppTheme } from '@/lib/theme/theme-provider';

import { Text } from './text';

export interface EmptyStateProps {
  /** SF Symbol (iOS) and Material Symbol (Android) names. */
  icon: { ios: string; android: string };
  title: string;
  body: string;
  /** Optional action below the text (a Button). */
  children?: ReactNode;
}

/** An icon tile, a heading, a sentence and an optional action, together on a surface card in the middle of the space. */
export function EmptyState({ icon, title, body, children }: EmptyStateProps) {
  const { colors, radiusRoles, borderWidths, spacing } = useAppTheme();
  return (
    <View accessible={false} style={{ flex: 1, alignItems: 'center', justifyContent: 'center', paddingHorizontal: spacing[2] }}>
      <View
        accessible={false}
        style={{
          alignSelf: 'stretch',
          alignItems: 'center',
          gap: spacing[3],
          padding: spacing[6],
          borderRadius: radiusRoles.card,
          borderWidth: borderWidths.hairline,
          borderColor: colors.border,
          backgroundColor: colors.card,
        }}>
        <View
          accessibilityElementsHidden
          importantForAccessibility="no-hide-descendants"
          style={{
            width: 56,
            height: 56,
            borderRadius: radiusRoles.control,
            backgroundColor: colors.primarySoft,
            alignItems: 'center',
            justifyContent: 'center',
          }}>
          <SymbolView name={{ ios: icon.ios, android: icon.android, web: icon.android } as SymbolViewProps['name']} size={28} tintColor={colors.brand} />
        </View>
        <Text variant="heading" style={{ textAlign: 'center' }}>
          {title}
        </Text>
        <Text tone="muted" style={{ textAlign: 'center', maxWidth: 320 }}>
          {body}
        </Text>
        {children ? <View style={{ alignSelf: 'stretch', marginTop: spacing[2], gap: spacing[3] }}>{children}</View> : null}
      </View>
    </View>
  );
}
