import { SymbolView } from 'expo-symbols';
import { Pressable, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { noticeLook } from '@/lib/theme/controls';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Text } from '../ui';

/**
 * A notice above the composer: who can read the conversation, why it is read-only, office hours. Spoken by screen readers
 * as it appears (polite live region), dismissible when it is only information about one message.
 */
export function Banner({
  tone = 'info',
  icon,
  title,
  body,
  onDismiss,
}: {
  tone?: 'info' | 'warning' | 'safety';
  icon: { ios: string; android: string };
  title?: string;
  body: string;
  onDismiss?: () => void;
}) {
  const t = useTranslations();
  const { colors, radiusRoles, spacing } = useAppTheme();
  const look = noticeLook(tone === 'info' ? 'info' : 'warning', colors);
  return (
    <View
      accessible
      accessibilityRole="summary"
      accessibilityLiveRegion="polite"
      accessibilityLabel={title ? `${title}. ${body}` : body}
      style={{ flexDirection: 'row', overflow: 'hidden', marginHorizontal: spacing[4], marginTop: spacing[2], borderRadius: radiusRoles.tag, backgroundColor: look.background }}>
      <View accessibilityElementsHidden importantForAccessibility="no-hide-descendants" style={{ width: 4, backgroundColor: look.bar }} />
      <View style={{ flex: 1, flexDirection: 'row', gap: spacing[3], padding: spacing[3] }}>
        <SymbolView name={{ ios: icon.ios, android: icon.android, web: icon.android } as never} size={20} tintColor={look.ink} />
        <View style={{ flex: 1, gap: 2 }}>
          {title ? (
            <Text variant="label" style={{ color: look.ink }}>
              {title}
            </Text>
          ) : null}
          <Text variant="callout">{body}</Text>
        </View>
        {onDismiss ? (
          <Pressable accessibilityRole="button" accessibilityLabel={t('common.done')} onPress={onDismiss} hitSlop={10}>
            <SymbolView name={{ ios: 'xmark', android: 'close', web: 'close' }} size={14} tintColor={colors.mutedForeground} />
          </Pressable>
        ) : null}
      </View>
    </View>
  );
}
