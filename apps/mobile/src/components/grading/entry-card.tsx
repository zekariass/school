import { router, type Href } from 'expo-router';
import { SymbolView, type SymbolViewProps } from 'expo-symbols';
import { Pressable, View } from 'react-native';

import { useAppTheme } from '@/lib/theme/theme-provider';

import { Text } from '../ui';

/**
 * A prominent card on a home screen (a student has five tabs already, so a new area is opened from the home screen). `quiet` is
 * the same entry as a plain row on the card colour, for areas that sit below a screen's main content (the tutor entries of a
 * guardian's home) and must not outshout it.
 */
export function EntryCard({ title, body, icon, href, quiet = false }: { title: string; body: string; icon: { ios: string; android: string }; href: Href; quiet?: boolean }) {
  const { colors, radii, spacing, minTouchTarget, scheme } = useAppTheme();
  if (quiet) {
    return (
      <Pressable
        accessibilityRole="button"
        accessibilityLabel={title}
        accessibilityHint={body}
        onPress={() => router.push(href)}
        style={{ flexDirection: 'row', alignItems: 'center', gap: spacing[3], minHeight: minTouchTarget + 8, paddingHorizontal: spacing[4], paddingVertical: spacing[3], borderRadius: radii.xl, backgroundColor: colors.card, borderWidth: scheme === 'dark' ? 1 : 0, borderColor: colors.border }}>
        <View accessibilityElementsHidden importantForAccessibility="no-hide-descendants" style={{ width: 36, height: 36, borderRadius: radii.lg, alignItems: 'center', justifyContent: 'center', backgroundColor: colors.accent }}>
          <SymbolView name={{ ios: icon.ios, android: icon.android, web: icon.android } as SymbolViewProps['name']} size={18} tintColor={colors.accentForeground} />
        </View>
        <View style={{ flex: 1 }}>
          <Text variant="label">{title}</Text>
          <Text variant="caption" numberOfLines={1}>
            {body}
          </Text>
        </View>
        <SymbolView name={{ ios: 'chevron.right', android: 'chevron_right', web: 'chevron_right' } as SymbolViewProps['name']} size={14} tintColor={colors.mutedForeground} />
      </Pressable>
    );
  }
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={title}
      accessibilityHint={body}
      onPress={() => router.push(href)}
      style={{ flexDirection: 'row', alignItems: 'center', gap: spacing[3], minHeight: minTouchTarget + 16, padding: spacing[4], borderRadius: radii['2xl'], backgroundColor: colors.accent }}>
      <SymbolView name={{ ios: icon.ios, android: icon.android, web: icon.android } as SymbolViewProps['name']} size={32} tintColor={colors.accentForeground} />
      <View style={{ flex: 1 }}>
        <Text variant="heading" style={{ color: colors.accentForeground }}>
          {title}
        </Text>
        <Text variant="caption" style={{ color: colors.accentForeground }}>
          {body}
        </Text>
      </View>
      <SymbolView name={{ ios: 'chevron.right', android: 'chevron_right', web: 'chevron_right' } as SymbolViewProps['name']} size={18} tintColor={colors.accentForeground} />
    </Pressable>
  );
}
