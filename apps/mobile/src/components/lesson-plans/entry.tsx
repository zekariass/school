import { router } from 'expo-router';
import { SymbolView, type SymbolViewProps } from 'expo-symbols';
import { Pressable, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { useLessonPlanSchools } from '@/lib/lesson-plans/queries';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Text } from '../ui';

/**
 * "Lesson plans" for a teacher (Classes tab): a card that shows only when one of the person's schools has lesson planning on and
 * the API says they write plans or may decide them (it ships off). It is a stack screen above the tabs, not a tab: every role
 * already has its (at most five) tabs.
 */
export function LessonPlansEntry() {
  const t = useTranslations();
  const { colors, radii, spacing, minTouchTarget } = useAppTheme();
  const { schools } = useLessonPlanSchools();
  if (schools.length === 0) return null;
  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={t('mobile.lessonPlans.entry.title')}
      accessibilityHint={t('mobile.lessonPlans.entry.body')}
      onPress={() => router.push('/lesson-plans')}
      style={{ flexDirection: 'row', alignItems: 'center', gap: spacing[3], minHeight: minTouchTarget + 16, padding: spacing[4], borderRadius: radii['2xl'], backgroundColor: colors.accent }}>
      <SymbolView name={{ ios: 'list.clipboard.fill', android: 'assignment', web: 'assignment' } as SymbolViewProps['name']} size={32} tintColor={colors.accentForeground} />
      <View style={{ flex: 1 }}>
        <Text variant="heading" style={{ color: colors.accentForeground }}>
          {t('mobile.lessonPlans.entry.title')}
        </Text>
        <Text variant="caption" style={{ color: colors.accentForeground }}>
          {t('mobile.lessonPlans.entry.body')}
        </Text>
      </View>
      <SymbolView name={{ ios: 'chevron.right', android: 'chevron_right', web: 'chevron_right' } as SymbolViewProps['name']} size={18} tintColor={colors.accentForeground} />
    </Pressable>
  );
}
