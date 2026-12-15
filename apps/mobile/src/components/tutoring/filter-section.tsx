import { SymbolView, type SymbolViewProps } from 'expo-symbols';
import { useState, type ReactNode } from 'react';
import { Pressable, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { useAppTheme } from '@/lib/theme/theme-provider';

import { Text } from '../ui';

/**
 * One collapsible section of a filter sheet: the title, how many of its filters are set (a number, never only a colour) and a chevron.
 * `forceOpen` keeps it open while it holds a problem the person has to see (a price or a time the API would refuse).
 */
export function FilterSection({
  title,
  count = 0,
  startOpen = false,
  forceOpen = false,
  children,
}: {
  title: string;
  count?: number;
  startOpen?: boolean;
  forceOpen?: boolean;
  children: ReactNode;
}) {
  const t = useTranslations();
  const { colors, radii, spacing, minTouchTarget } = useAppTheme();
  const [open, setOpen] = useState(startOpen);
  const shown = open || forceOpen;
  return (
    <View style={{ borderRadius: radii.xl, borderWidth: 1, borderColor: colors.border, overflow: 'hidden' }}>
      <Pressable
        accessibilityRole="button"
        accessibilityLabel={count > 0 ? t('mobile.tutoring.filters.sectionSet', { title, count }) : title}
        accessibilityState={{ expanded: shown }}
        onPress={() => setOpen(!shown)}
        style={{ minHeight: minTouchTarget, flexDirection: 'row', alignItems: 'center', gap: spacing[3], paddingHorizontal: spacing[4], backgroundColor: colors.muted }}>
        <Text variant="label" style={{ flex: 1 }}>
          {title}
        </Text>
        {count > 0 ? (
          <View accessibilityElementsHidden importantForAccessibility="no-hide-descendants" style={{ minWidth: 24, height: 24, borderRadius: 12, paddingHorizontal: 6, alignItems: 'center', justifyContent: 'center', backgroundColor: colors.primary }}>
            <Text dense variant="caption" style={{ color: colors.primaryForeground }}>
              {count}
            </Text>
          </View>
        ) : null}
        <View accessibilityElementsHidden importantForAccessibility="no-hide-descendants">
          <SymbolView name={{ ios: shown ? 'chevron.up' : 'chevron.down', android: shown ? 'expand_less' : 'expand_more', web: 'expand_more' } as SymbolViewProps['name']} size={14} tintColor={colors.primary} />
        </View>
      </Pressable>
      {shown ? <View style={{ padding: spacing[4], gap: spacing[4] }}>{children}</View> : null}
    </View>
  );
}
