import { router, type Href } from 'expo-router';
import { SymbolView, type SymbolViewProps } from 'expo-symbols';
import { Pressable, View } from 'react-native';

import { useAppTheme } from '@/lib/theme/theme-provider';

import { Text } from '../ui';

/** A prominent card on a home screen (a student has five tabs already, so a new area is opened from the home screen). */
export function EntryCard({ title, body, icon, href }: { title: string; body: string; icon: { ios: string; android: string }; href: Href }) {
  const { colors, radii, spacing, minTouchTarget } = useAppTheme();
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
