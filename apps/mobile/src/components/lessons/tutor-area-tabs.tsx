import { router, type Href } from 'expo-router';
import { SymbolView, type SymbolViewProps } from 'expo-symbols';
import { Pressable, ScrollView } from 'react-native';
import { useTranslations } from 'use-intl';

import { useMyClasses } from '@/lib/groups/queries';
import { useReviewsProbe } from '@/lib/reviews/queries';
import { reviewsAreOn } from '@/lib/reviews/rules';
import { homeAvailable } from '@/lib/tutoring/service-form';
import { useOwnServices } from '@/lib/tutoring/queries';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Text } from '../ui';

export type TutorAreaTab = 'services' | 'lessons' | 'groups' | 'reviews' | 'home' | 'wallet' | 'verification';

const TABS = [
  { key: 'services', href: '/tutor-services', label: 'mobile.lessons.tutor.tabs.services', ios: 'slider.horizontal.3', android: 'tune' },
  { key: 'lessons', href: '/tutor-services/lessons', label: 'mobile.lessons.tutor.tabs.lessons', ios: 'calendar', android: 'calendar_month' },
  { key: 'groups', href: '/tutor-services/group-classes', label: 'mobile.lessons.tutor.tabs.groups', ios: 'person.3.fill', android: 'groups' },
  { key: 'reviews', href: '/tutor-services/reviews', label: 'mobile.lessons.tutor.tabs.reviews', ios: 'star.fill', android: 'star' },
  { key: 'home', href: '/tutor-services/home-requests', label: 'mobile.lessons.tutor.tabs.home', ios: 'house.fill', android: 'home' },
  { key: 'wallet', href: '/tutor-services/wallet', label: 'mobile.lessons.tutor.tabs.wallet', ios: 'creditcard.fill', android: 'account_balance_wallet' },
  { key: 'verification', href: '/tutor-services/verification', label: 'mobile.lessons.tutor.tabs.verification', ios: 'checkmark.shield.fill', android: 'verified_user' },
] as const satisfies readonly { key: TutorAreaTab; href: Href; label: string; ios: string; android: string }[];

/**
 * The tutor's own area: Services, Lessons, Group classes, Home requests, Wallet (Home requests only where the services answer says home lessons are on, or when the screen is open on it; Group classes only once the API lets the tutor read their classes, which is asked once and not again while it says group classes are off: `useMyClasses`; Reviews only once the API says reviews are on, `useReviewsProbe`). One scrolling row of 44 pt pills, the active one solid primary with white text
 * (the same look as the family's segments); a switch replaces the screen, so Back leaves the area. Drawn only inside
 * `TutorGate`, i.e. when the API says this person is a tutor with a profile.
 */
export function TutorAreaTabs({ active }: { active: TutorAreaTab }) {
  const t = useTranslations();
  const { colors, radiusRoles, controlHeights, borderWidths, spacing, minTouchTarget } = useAppTheme();
  const services = useOwnServices();
  const classes = useMyClasses();
  // Reviews: offered once the API says reviews are on in the tutor's country (the summary's `reviewsEnabled`), or when the screen is open on it.
  const reviews = useReviewsProbe();
  const tabs = TABS.filter(
    (tab) =>
      (tab.key !== 'home' || active === 'home' || homeAvailable(services.data)) &&
      (tab.key !== 'groups' || active === 'groups' || classes.data !== undefined) &&
      (tab.key !== 'reviews' || active === 'reviews' || reviewsAreOn(reviews.data?.summary)),
  );
  return (
    <ScrollView horizontal showsHorizontalScrollIndicator={false} accessibilityRole="tablist" accessibilityLabel={t('mobile.lessons.tutor.tabs.label')} contentContainerStyle={{ gap: spacing[2], paddingVertical: 2 }} style={{ flexGrow: 0 }}>
      {tabs.map((tab) => {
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
            hitSlop={Math.max(0, Math.ceil((minTouchTarget - controlHeights.dense) / 2))}
            style={{ minHeight: controlHeights.dense, paddingHorizontal: spacing[4], flexDirection: 'row', alignItems: 'center', gap: spacing[2], borderRadius: radiusRoles.control, borderWidth: borderWidths.hairline, borderColor: on ? colors.primary : colors.border, backgroundColor: on ? colors.primary : colors.raised }}>
            <SymbolView name={{ ios: tab.ios, android: tab.android, web: tab.android } as SymbolViewProps['name']} size={18} tintColor={on ? colors.primaryForeground : colors.mutedForeground} />
            <Text dense variant="button" style={{ color: on ? colors.primaryForeground : colors.foreground }}>
              {t(tab.label)}
            </Text>
          </Pressable>
        );
      })}
    </ScrollView>
  );
}
