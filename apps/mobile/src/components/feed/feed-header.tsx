import { router } from 'expo-router';
import { SymbolView } from 'expo-symbols';
import { useState } from 'react';
import { Pressable, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { useTranslations } from 'use-intl';

import { useMe } from '@/lib/auth/use-me';
import { isSwitchable } from '@/lib/feed/header';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Avatar } from '../avatar';
import { NotificationBell } from '../notification-bell';
import { Sheet, Text } from '../ui';
import { SCREEN_INSET } from '@/lib/theme/layout';

export interface HeaderSwitcher {
  /** Names the choice for screen readers and the sheet ("Show posts about", "Which feed"). */
  label: string;
  options: readonly { value: string; label: string }[];
  value: string;
  onChange: (value: string) => void;
}

export interface FeedHeaderProps {
  /** The small line above the title (the school, and the class for a child). */
  eyebrow?: string | null | undefined;
  title: string;
  /** Names the round logo (the school's initials; the school's logo is not part of the API yet). */
  schoolName?: string | null | undefined;
  /** The title becomes a dropdown (class or child switcher) when there is more than one option. */
  switcher?: HeaderSwitcher | undefined;
  /** Pad for the status bar (tab screens, which have no native header). */
  insetTop?: boolean;
  /** The user's picture and the bell: not in the developer preview, which has no account. */
  withAccount?: boolean;
}

/**
 * The top of a feed: the school's logo tile, the school above the class (or child), a dropdown to switch, the notification bell
 * and the user's picture, on the page colour (no band). Every colour comes from the theme.
 */
export function FeedHeader({ eyebrow, title, schoolName, switcher, insetTop = false, withAccount = true }: FeedHeaderProps) {
  const t = useTranslations();
  const { colors, radii, spacing, minTouchTarget } = useAppTheme();
  const insets = useSafeAreaInsets();
  const me = useMe();
  const [open, setOpen] = useState(false);
  const switchable = !!switcher && isSwitchable(switcher.options);

  const titleText = (
    <View style={{ flexDirection: 'row', alignItems: 'center', gap: spacing[1] }}>
      <Text variant="title2" numberOfLines={1} adjustsFontSizeToFit minimumFontScale={0.8} style={{ flexShrink: 1 }}>
        {title}
      </Text>
      {switchable ? <SymbolView name={{ ios: 'chevron.down', android: 'expand_more', web: 'expand_more' }} size={18} tintColor={colors.foreground} /> : null}
    </View>
  );

  return (
    <View>
      <View
        style={{
          paddingTop: (insetTop ? insets.top : 0) + spacing[2],
          paddingBottom: spacing[2],
          paddingHorizontal: SCREEN_INSET,
        }}>
        <View style={{ flexDirection: 'row', alignItems: 'center', gap: spacing[3] }}>
          <View accessibilityElementsHidden importantForAccessibility="no-hide-descendants" style={{ borderRadius: radii.lg, overflow: 'hidden' }}>
            <Avatar name={schoolName ?? title} seed={schoolName ?? title} size={40} maxInitials={2} />
          </View>
          <View style={{ flex: 1 }}>
            {eyebrow ? (
              <Text variant="caption" numberOfLines={1}>
                {eyebrow}
              </Text>
            ) : null}
            {switchable ? (
              <Pressable
                accessibilityRole="button"
                accessibilityLabel={`${switcher.label}: ${title}`}
                onPress={() => setOpen(true)}
                hitSlop={6}
                style={{ minHeight: minTouchTarget, justifyContent: 'center' }}>
                {titleText}
              </Pressable>
            ) : (
              <View accessibilityRole="header" style={{ minHeight: minTouchTarget, justifyContent: 'center' }}>
                {titleText}
              </View>
            )}
          </View>
          {withAccount ? (
            <>
              <NotificationBell />
              <Pressable
                accessibilityRole="button"
                accessibilityLabel={t('mobile.feed.header.profile')}
                onPress={() => router.push('/settings')}
                hitSlop={4}
                style={{ width: minTouchTarget, height: minTouchTarget, alignItems: 'center', justifyContent: 'center' }}>
                <Avatar mediaId={me.data?.avatar?.id} name={me.data?.displayName ?? ''} seed={me.data?.id} size={40} maxInitials={2} memoryOnly />
              </Pressable>
            </>
          ) : null}
        </View>
      </View>
      {switchable ? (
        <Sheet visible={open} onClose={() => setOpen(false)} title={switcher.label}>
          <View accessibilityRole="radiogroup" accessibilityLabel={switcher.label} style={{ gap: spacing[1] }}>
            {switcher.options.map((option) => {
              const selected = option.value === switcher.value;
              return (
                <Pressable
                  key={option.value}
                  accessibilityRole="radio"
                  accessibilityState={{ selected }}
                  accessibilityLabel={option.label}
                  onPress={() => {
                    setOpen(false);
                    if (!selected) switcher.onChange(option.value);
                  }}
                  style={({ pressed }) => ({
                    minHeight: minTouchTarget,
                    flexDirection: 'row',
                    alignItems: 'center',
                    justifyContent: 'space-between',
                    gap: spacing[3],
                    paddingHorizontal: spacing[3],
                    borderRadius: radii.lg,
                    backgroundColor: pressed ? colors.pressed : 'transparent',
                  })}>
                  <Text variant="label" style={{ flex: 1 }}>
                    {option.label}
                  </Text>
                  {selected ? <SymbolView name={{ ios: 'checkmark', android: 'check', web: 'check' }} size={18} tintColor={colors.brand} /> : null}
                </Pressable>
              );
            })}
          </View>
        </Sheet>
      ) : null}
    </View>
  );
}
