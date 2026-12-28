import { SymbolView } from 'expo-symbols';
import type { ReactNode } from 'react';
import { Pressable, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';

import { useSession } from '@/lib/session/session-provider';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { AnnouncementsButton } from './announcements/announcements-button';
import { NotificationBell } from './notification-bell';
import { Text } from './ui';

export interface TabHeaderProps {
  /** Without a title, only the two buttons (the placeholder screens). */
  title?: string;
  /** One muted line under the title, only where the screen needs it. */
  subtitle?: string | null | undefined;
  /** A picture before the title (the profile). */
  leading?: ReactNode;
  /** The title is a chooser (the feed's child or class): it shows a chevron and opens on press. */
  chooser?: { label: string; onPress: () => void } | undefined;
  /** Pad for the status bar (screens whose header scrolls with a list that reaches under it). */
  insetTop?: boolean;
  /** A round "more" button before the announcements button, for the screen's own menu (messages, the feed's "My posts"). */
  menu?: { label: string; onPress: () => void } | undefined;
}

/**
 * The slim top of every tab screen: one row on the page colour with the title at the start and the announcements button and
 * notification bell (round buttons) at the end. No band, no fill. The buttons are hidden in the developer preview, which has
 * no account behind it.
 */
export function TabHeader({ title, subtitle, leading, chooser, insetTop = false, menu }: TabHeaderProps = {}) {
  const { preview } = useSession();
  const { colors, spacing, minTouchTarget, text } = useAppTheme();
  const insets = useSafeAreaInsets();
  if (!title && preview) return null;

  // The title is a step smaller than a screen title, in the heading face's heaviest weight.
  const base = text('title');
  const titleStyle = { fontFamily: text('display').fontFamily, fontSize: 25, lineHeight: Math.round((25 * base.lineHeight) / base.fontSize) };
  const titleText = title ? (
    <View style={{ flexDirection: 'row', alignItems: 'center', gap: spacing[1] }}>
      <Text variant="title" numberOfLines={chooser ? 1 : 2} adjustsFontSizeToFit minimumFontScale={0.75} style={[titleStyle, { flexShrink: 1 }]}>
        {title}
      </Text>
      {chooser ? <SymbolView name={{ ios: 'chevron.down', android: 'expand_more', web: 'expand_more' }} size={18} tintColor={colors.foreground} /> : null}
    </View>
  ) : null;

  return (
    <View style={{ minHeight: 56, flexDirection: 'row', alignItems: 'center', gap: spacing[3], paddingTop: insetTop ? insets.top : 0 }}>
      {leading ? <View>{leading}</View> : null}
      <View style={{ flex: 1 }}>
        {chooser && title ? (
          <Pressable
            accessibilityRole="button"
            accessibilityLabel={`${chooser.label}: ${title}`}
            onPress={chooser.onPress}
            hitSlop={6}
            style={{ minHeight: minTouchTarget, justifyContent: 'center' }}>
            {titleText}
          </Pressable>
        ) : (
          titleText
        )}
        {subtitle ? (
          <Text variant="caption" numberOfLines={1}>
            {subtitle}
          </Text>
        ) : null}
      </View>
      {preview ? null : (
        <View style={{ flexDirection: 'row', alignItems: 'center', gap: spacing[2] }}>
          {menu ? (
            <Pressable
              accessibilityRole="button"
              accessibilityLabel={menu.label}
              onPress={menu.onPress}
              hitSlop={4}
              style={({ pressed }) => ({
                width: minTouchTarget,
                height: minTouchTarget,
                alignItems: 'center',
                justifyContent: 'center',
                borderRadius: minTouchTarget / 2,
                backgroundColor: pressed ? colors.pressed : colors.secondary,
              })}>
              <SymbolView name={{ ios: 'ellipsis', android: 'more_horiz', web: 'more_horiz' }} size={22} tintColor={colors.brand} />
            </Pressable>
          ) : null}
          <AnnouncementsButton />
          <NotificationBell />
        </View>
      )}
    </View>
  );
}
