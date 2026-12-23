import { SymbolView, type SymbolViewProps } from 'expo-symbols';
import type { ReactNode } from 'react';
import { View, type ViewProps } from 'react-native';

import { noticeLook, type NoticeTone } from '@/lib/theme/controls';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Text } from './text';

export type { NoticeTone };

const ICONS: Record<NoticeTone, { ios: string; android: string }> = {
  neutral: { ios: 'info.circle.fill', android: 'info' },
  info: { ios: 'info.circle.fill', android: 'info' },
  success: { ios: 'checkmark.circle.fill', android: 'check_circle' },
  warning: { ios: 'exclamationmark.triangle.fill', android: 'warning' },
  danger: { ios: 'exclamationmark.octagon.fill', android: 'error' },
};

export interface NoticeProps extends Omit<ViewProps, 'children'> {
  tone?: NoticeTone;
  title?: string | undefined;
  /** The sentence (or a node, for text with its own styling). */
  children?: ReactNode;
  /** An action under the text (a ghost Button, or a link). */
  action?: ReactNode;
}

/**
 * A notice: the tone's soft fill, a 4 px bar of the tone's solid colour on the start side, radius 4, the tone's icon, a title, a
 * sentence and an optional action. The tone is never carried by colour alone: the icon differs and the words say what happened.
 */
export function Notice({ tone = 'info', title, children, action, style, ...props }: NoticeProps) {
  const { colors, radiusRoles, spacing } = useAppTheme();
  const look = noticeLook(tone, colors);
  const icon = ICONS[tone];
  return (
    <View
      {...props}
      style={[{ flexDirection: 'row', overflow: 'hidden', borderRadius: radiusRoles.tag, backgroundColor: look.background }, style]}>
      <View accessibilityElementsHidden importantForAccessibility="no-hide-descendants" style={{ width: 4, backgroundColor: look.bar }} />
      <View accessibilityElementsHidden importantForAccessibility="no-hide-descendants" style={{ paddingStart: spacing[3], paddingTop: spacing[3] }}>
        <SymbolView name={{ ios: icon.ios, android: icon.android, web: icon.android } as SymbolViewProps['name']} size={20} tintColor={look.ink} />
      </View>
      <View style={{ flex: 1, gap: spacing[2], padding: spacing[3] }}>
        {title ? (
          <Text variant="label" style={{ color: look.ink }}>
            {title}
          </Text>
        ) : null}
        {typeof children === 'string' ? <Text variant="callout">{children}</Text> : children}
        {action ? <View style={{ alignSelf: 'flex-start' }}>{action}</View> : null}
      </View>
    </View>
  );
}
