import { router, type Href } from 'expo-router';
import { SymbolView, type SymbolViewProps } from 'expo-symbols';
import { useRef, type ComponentRef } from 'react';
import { Pressable, ScrollView } from 'react-native';
import { useTranslations } from 'use-intl';

import { useAppTheme } from '@/lib/theme/theme-provider';

import { Text } from '../ui';

export type TutoringTab = 'find' | 'groups' | 'lessons' | 'saved' | 'children';

const TABS = [
  { key: 'find', href: '/tutor-directory', label: 'mobile.tutoring.tabs.find', ios: 'magnifyingglass', android: 'search' },
  { key: 'groups', href: '/tutor-directory/group-classes', label: 'mobile.tutoring.tabs.groups', ios: 'person.3.fill', android: 'groups' },
  { key: 'lessons', href: '/tutor-directory/lessons', label: 'mobile.tutoring.tabs.lessons', ios: 'calendar', android: 'calendar_month' },
  { key: 'saved', href: '/tutor-directory/saved', label: 'mobile.tutoring.tabs.saved', ios: 'heart.fill', android: 'favorite' },
  { key: 'children', href: '/tutor-directory/children', label: 'mobile.tutoring.tabs.children', ios: 'figure.and.child.holdinghands', android: 'family_restroom' },
] as const satisfies readonly { key: TutoringTab; href: Href; label: string; ios: string; android: string }[];

/**
 * The segments of the Tutors area: Find a tutor, Group classes, My lessons, Saved, My children. One row of pills that scrolls on a small
 * phone; every pill is a screen of its own (a switch replaces the screen, so Back leaves the area). The active pill is the solid
 * primary colour with white text (the segmented control's look); the row scrolls the active pill into view, so it is never
 * cut off at the edge. Drawn only inside `DirectoryGate`, i.e. when the API
 * says this person may use the directory.
 */
export function TutoringTabs({ active }: { active: TutoringTab }) {
  const t = useTranslations();
  const { colors, radiusRoles, controlHeights, borderWidths, spacing, minTouchTarget } = useAppTheme();
  const row = useRef<ComponentRef<typeof ScrollView>>(null);
  return (
    <ScrollView
      ref={row}
      horizontal
      showsHorizontalScrollIndicator={false}
      accessibilityRole="tablist"
      accessibilityLabel={t('mobile.tutoring.tabs.label')}
      contentContainerStyle={{ gap: spacing[2], paddingVertical: 2 }}
      style={{ flexGrow: 0 }}>
      {TABS.map((tab) => {
        const on = tab.key === active;
        return (
          <Pressable
            key={tab.key}
            accessibilityRole="tab"
            accessibilityState={{ selected: on }}
            accessibilityLabel={t(tab.label)}
            onLayout={on ? (event) => row.current?.scrollTo({ x: Math.max(0, event.nativeEvent.layout.x - spacing[4]), animated: false }) : undefined}
            onPress={() => {
              if (!on) router.replace(tab.href);
            }}
            hitSlop={Math.max(0, Math.ceil((minTouchTarget - controlHeights.dense) / 2))}
            style={{
              minHeight: controlHeights.dense,
              paddingHorizontal: spacing[4],
              flexDirection: 'row',
              alignItems: 'center',
              gap: spacing[2],
              borderRadius: radiusRoles.control,
              borderWidth: borderWidths.hairline,
              borderColor: on ? colors.primary : colors.border,
              backgroundColor: on ? colors.primary : colors.raised,
            }}>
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
