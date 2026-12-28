import { SymbolView } from 'expo-symbols';
import { useState } from 'react';
import { Pressable, View } from 'react-native';

import { isSwitchable } from '@/lib/feed/header';
import { useAppTheme } from '@/lib/theme/theme-provider';
import { SCREEN_INSET } from '@/lib/theme/layout';

import { TabHeader } from '../tab-header';
import { Sheet, Text } from '../ui';

export interface HeaderSwitcher {
  /** Names the choice for screen readers and the sheet ("Show posts about", "Which feed"). */
  label: string;
  options: readonly { value: string; label: string }[];
  value: string;
  onChange: (value: string) => void;
}

export interface FeedHeaderProps {
  /** The muted line under the title (the school, and the class for a child). */
  eyebrow?: string | null | undefined;
  title: string;
  /** The title becomes a dropdown (class or child switcher) when there is more than one option. */
  switcher?: HeaderSwitcher | undefined;
  /** Pad for the status bar (tab screens, which have no native header). */
  insetTop?: boolean;
  /** The round "more" button of the slim header (the guardian feed's "My posts"). */
  menu?: { label: string; onPress: () => void } | undefined;
}

/** The top of a feed: the slim tab header, with the class or child chooser in the title's place. */
export function FeedHeader({ eyebrow, title, switcher, insetTop = false, menu }: FeedHeaderProps) {
  const { colors, radii, spacing, minTouchTarget } = useAppTheme();
  const [open, setOpen] = useState(false);
  const switchable = !!switcher && isSwitchable(switcher.options);

  return (
    <View style={{ paddingHorizontal: SCREEN_INSET, paddingVertical: spacing[1] }}>
      <TabHeader
        title={title}
        subtitle={eyebrow}
        insetTop={insetTop}
        chooser={switchable ? { label: switcher.label, onPress: () => setOpen(true) } : undefined}
        menu={menu}
      />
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
