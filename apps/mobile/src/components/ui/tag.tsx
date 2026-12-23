import { SymbolView, type SymbolViewProps } from 'expo-symbols';
import type { ReactNode } from 'react';
import { View } from 'react-native';

import { tagLook, type TagTone } from '@/lib/theme/controls';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Text } from './text';

export type { TagTone };

export interface TagProps {
  label: string;
  /** A decorative icon before the word (hidden from screen readers: the word carries the meaning). */
  icon?: { ios: string; android: string } | undefined;
  tone?: TagTone;
  /** Draw the icon only; the label is still what a screen reader says. */
  iconOnly?: boolean;
}

/**
 * A small read-only tag for a fact (a subject, a kind of lesson, a class) or a status: a capsule, a soft tone fill, a word with an
 * optional icon, and for the four status tones a dot in the tone's solid colour; theme colours only. It is not a control; filters use `ChipSelect`.
 */
export function Tag({ label, icon, tone = 'neutral', iconOnly = false }: TagProps) {
  const { colors, radiusRoles, spacing } = useAppTheme();
  const look = tagLook(tone, colors);
  const bg = look.background;
  const fg = look.ink;
  return (
    <View
      accessible={iconOnly}
      accessibilityLabel={iconOnly ? label : undefined}
      style={{ flexDirection: 'row', alignItems: 'center', gap: spacing[1], paddingHorizontal: iconOnly ? 8 : 10, paddingVertical: 4, borderRadius: radiusRoles.tag, backgroundColor: bg }}>
      {look.dot ? <View accessibilityElementsHidden importantForAccessibility="no-hide-descendants" style={{ width: 8, height: 8, borderRadius: 4, backgroundColor: look.dot }} /> : null}
      {icon ? (
        <View accessibilityElementsHidden importantForAccessibility="no-hide-descendants">
          <SymbolView name={{ ios: icon.ios, android: icon.android, web: icon.android } as SymbolViewProps['name']} size={14} tintColor={fg} />
        </View>
      ) : null}
      {iconOnly ? null : (
        <Text variant="caption" dense style={{ color: fg }}>
          {label}
        </Text>
      )}
    </View>
  );
}

/** Tags in a row that wraps. */
export function TagRow({ children }: { children: ReactNode }) {
  const { spacing } = useAppTheme();
  return <View style={{ flexDirection: 'row', flexWrap: 'wrap', gap: spacing[2] }}>{children}</View>;
}
