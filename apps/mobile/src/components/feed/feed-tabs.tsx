import { SymbolView } from 'expo-symbols';
import { Pressable, ScrollView, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { FEED_TABS, TAB_ICON, TAB_LABEL_KEY, type FeedTab } from '@/lib/feed/tabs';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Text } from '../ui';
import { SCREEN_INSET } from '@/lib/theme/layout';

/**
 * The strip under the header: Feed, Photos, Activities, Achievements as a light row of text tabs with an icon beside each; the
 * chosen one is in the brand colour with a line under it. It scrolls sideways when the words do not fit. A tab list for screen
 * readers (each tab says whether it is selected). The tabs are server-side filters: choosing one loads that list from the API,
 * it never filters what is already on the screen.
 */
export function FeedTabs({ value, onChange }: { value: FeedTab; onChange: (tab: FeedTab) => void }) {
  const t = useTranslations();
  const { colors, spacing, minTouchTarget, borderWidths } = useAppTheme();

  return (
    <View style={{ borderBottomWidth: borderWidths.hairline, borderBottomColor: colors.border }}>
      <ScrollView
        horizontal
        showsHorizontalScrollIndicator={false}
        accessibilityRole="tablist"
        accessibilityLabel={t('mobile.feed.tabs.label')}
        contentContainerStyle={{ flexGrow: 1, gap: spacing[2], paddingHorizontal: SCREEN_INSET }}>
        {FEED_TABS.map((tab) => {
          const selected = tab === value;
          const label = t(TAB_LABEL_KEY[tab]);
          const tint = selected ? colors.brand : colors.mutedForeground;
          return (
            <Pressable
              key={tab}
              accessibilityRole="tab"
              accessibilityState={{ selected }}
              accessibilityLabel={label}
              onPress={() => onChange(tab)}
              style={{
                flexGrow: 1,
                minHeight: minTouchTarget,
                flexDirection: 'row',
                alignItems: 'center',
                justifyContent: 'center',
                gap: spacing[1],
                paddingHorizontal: spacing[1],
                borderBottomWidth: 3,
                borderBottomColor: selected ? colors.primary : 'transparent',
              }}>
              <SymbolView name={{ ios: TAB_ICON[tab].ios, android: TAB_ICON[tab].android, web: TAB_ICON[tab].android } as never} size={15} tintColor={tint} />
              <Text dense variant="label" numberOfLines={1} style={{ color: tint, fontSize: 14, lineHeight: 20 }}>
                {label}
              </Text>
            </Pressable>
          );
        })}
      </ScrollView>
    </View>
  );
}
