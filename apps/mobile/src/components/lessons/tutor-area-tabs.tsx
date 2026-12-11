import { router, type Href } from 'expo-router';
import { SymbolView, type SymbolViewProps } from 'expo-symbols';
import { Pressable, ScrollView } from 'react-native';
import { useTranslations } from 'use-intl';

import { useAppTheme } from '@/lib/theme/theme-provider';

import { Text } from '../ui';

export type TutorAreaTab = 'services' | 'lessons' | 'wallet';

const TABS = [
  { key: 'services', href: '/tutor-services', label: 'mobile.lessons.tutor.tabs.services', ios: 'slider.horizontal.3', android: 'tune' },
  { key: 'lessons', href: '/tutor-services/lessons', label: 'mobile.lessons.tutor.tabs.lessons', ios: 'calendar', android: 'calendar_month' },
  { key: 'wallet', href: '/tutor-services/wallet', label: 'mobile.lessons.tutor.tabs.wallet', ios: 'creditcard.fill', android: 'account_balance_wallet' },
] as const satisfies readonly { key: TutorAreaTab; href: Href; label: string; ios: string; android: string }[];

/**
 * The tutor's own area: Services, Lessons, Wallet. One scrolling row of 44 pt pills, the active one the soft brand colour with a
 * primary icon (the same look as the family's segments); a switch replaces the screen, so Back leaves the area. Drawn only inside
 * `TutorGate`, i.e. when the API says this person is a tutor with a profile.
 */
export function TutorAreaTabs({ active }: { active: TutorAreaTab }) {
  const t = useTranslations();
  const { colors, radii, spacing, minTouchTarget } = useAppTheme();
  return (
    <ScrollView horizontal showsHorizontalScrollIndicator={false} accessibilityRole="tablist" accessibilityLabel={t('mobile.lessons.tutor.tabs.label')} contentContainerStyle={{ gap: spacing[2], paddingVertical: 2 }} style={{ flexGrow: 0 }}>
      {TABS.map((tab) => {
        const on = tab.key === active;
        return (
          <Pressable
            key={tab.key}
            accessibilityRole="tab"
            accessibilityState={{ selected: on }}
            accessibilityLabel={t(tab.label)}
            onPress={() => {
              if (!on) router.replace(tab.href);
            }}
            style={{ minHeight: minTouchTarget, paddingHorizontal: spacing[4], flexDirection: 'row', alignItems: 'center', gap: spacing[2], borderRadius: radii.full, backgroundColor: on ? colors.accent : colors.muted }}>
            <SymbolView name={{ ios: tab.ios, android: tab.android, web: tab.android } as SymbolViewProps['name']} size={18} tintColor={on ? colors.primary : colors.mutedForeground} />
            <Text dense variant="label" style={{ color: on ? colors.accentForeground : colors.foreground }}>
              {t(tab.label)}
            </Text>
          </Pressable>
        );
      })}
    </ScrollView>
  );
}
