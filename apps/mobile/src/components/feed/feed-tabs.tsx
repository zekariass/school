import { SymbolView } from 'expo-symbols';
import { Pressable, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { FEED_TABS, TAB_ICON, TAB_LABEL_KEY, type FeedTab } from '@/lib/feed/tabs';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Text } from '../ui';
import { SCREEN_INSET } from '@/lib/theme/layout';

/**
 * The strip under the header: Feed, Photos, Activities, Achievements, one row of equal tabs in a raised bar (the segmented control's
 * look, with an icon above each label); the chosen tab is filled. A tab list for screen readers (each tab says whether it is selected). The tabs are server-side
 * filters: choosing one loads that list from the API, it never filters what is already on the screen.
 */
export function FeedTabs({ value, onChange }: { value: FeedTab; onChange: (tab: FeedTab) => void }) {
  const t = useTranslations();
  const { colors, radiusRoles, spacing, minTouchTarget } = useAppTheme();

  return (
    <View
      accessibilityRole="tablist"
      accessibilityLabel={t('mobile.feed.tabs.label')}
      style={{
        flexDirection: 'row',
        gap: spacing[1],
        marginHorizontal: SCREEN_INSET,
        padding: 3,
        borderRadius: radiusRoles.control,
        backgroundColor: colors.raised,
        borderWidth: 1.5,
        borderColor: colors.borderStrong,
      }}>
      {FEED_TABS.map((tab) => {
        const selected = tab === value;
        const label = t(TAB_LABEL_KEY[tab]);
        const tint = selected ? colors.primaryForeground : colors.mutedForeground;
        return (
          <Pressable
            key={tab}
            accessibilityRole="tab"
            accessibilityState={{ selected }}
            accessibilityLabel={label}
            onPress={() => onChange(tab)}
            style={{
              flex: 1,
              minHeight: minTouchTarget,
              alignItems: 'center',
              justifyContent: 'center',
              gap: 1,
              paddingHorizontal: 2,
              borderRadius: radiusRoles.tag,
              backgroundColor: selected ? colors.primary : 'transparent',
            }}>
            <SymbolView name={{ ios: TAB_ICON[tab].ios, android: TAB_ICON[tab].android, web: TAB_ICON[tab].android } as never} size={17} tintColor={tint} />
            <Text dense variant="caption" numberOfLines={1} adjustsFontSizeToFit minimumFontScale={0.75} style={{ color: tint, fontSize: 12, lineHeight: 16 }}>
              {label}
            </Text>
          </Pressable>
        );
      })}
    </View>
  );
}
