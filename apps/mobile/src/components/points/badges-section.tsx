import { router } from 'expo-router';
import { SymbolView, type SymbolViewProps } from 'expo-symbols';
import { Pressable, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { Card, Text } from '@/components/ui';
import { useFormatInstant } from '@/lib/calendar/use-format-instant';
import { iconFor } from '@/lib/points/categories';
import type { StudentBadge } from '@/lib/points/queries';
import { useAppTheme } from '@/lib/theme/theme-provider';

/**
 * Badges a student earned (class and school points only; home points never earn them). With `certificates` (only when the points
 * view said `certificatesAvailable`: the API's flag, never guessed) each badge also offers its printable certificate.
 */
export function BadgesSection({
  badges,
  certificates,
}: {
  badges: readonly StudentBadge[];
  certificates?: { schoolId: string; studentId: string } | undefined;
}) {
  const t = useTranslations();
  const { colors, radiusRoles, spacing, minTouchTarget } = useAppTheme();
  const format = useFormatInstant();

  return (
    <Card>
      <Text variant="heading">{t('mobile.points.badges.title')}</Text>
      {badges.length === 0 ? (
        <Text tone="muted">{t('mobile.points.badges.empty')}</Text>
      ) : (
        <View style={{ flexDirection: 'row', flexWrap: 'wrap', gap: spacing[3] }}>
          {badges.map((badge) => {
            const icon = iconFor(badge.icon);
            return (
              <View
                key={badge.badgeId}
                style={{ width: '47%', alignItems: 'center', gap: spacing[2], padding: spacing[3], borderRadius: radiusRoles.control, backgroundColor: colors.highlight }}>
                <View
                  accessible
                  accessibilityLabel={[badge.name, badge.description, t('mobile.points.badges.earned', { date: format(badge.awardedAt) })]
                    .filter(Boolean)
                    .join(', ')}
                  style={{ alignItems: 'center', gap: spacing[1], alignSelf: 'stretch' }}>
                  <SymbolView
                    name={{ ios: icon.ios, android: icon.android, web: icon.android } as SymbolViewProps['name']}
                    size={36}
                    tintColor={colors.highlightForeground}
                  />
                  <Text variant="label" style={{ textAlign: 'center', color: colors.highlightForeground }} numberOfLines={2}>
                    {badge.name}
                  </Text>
                  <Text variant="caption" style={{ textAlign: 'center', color: colors.highlightForeground }} numberOfLines={1}>
                    {format(badge.awardedAt)}
                  </Text>
                </View>
                {certificates ? (
                  <Pressable
                    accessibilityRole="button"
                    accessibilityLabel={t('mobile.certificates.badges.openLabel', { badge: badge.name })}
                    hitSlop={4}
                    onPress={() =>
                      router.push({
                        pathname: '/certificate/[schoolId]/[studentId]/[badgeId]',
                        params: { schoolId: certificates.schoolId, studentId: certificates.studentId, badgeId: badge.badgeId },
                      })
                    }
                    style={({ pressed }) => ({
                      minHeight: minTouchTarget,
                      alignSelf: 'stretch',
                      flexDirection: 'row',
                      alignItems: 'center',
                      justifyContent: 'center',
                      gap: spacing[1],
                      paddingHorizontal: spacing[3],
                      borderRadius: radiusRoles.button,
                      backgroundColor: pressed ? colors.pressed : colors.card,
                    })}>
                    <Text variant="label" dense numberOfLines={1} style={{ color: colors.brand }}>
                      {t('mobile.certificates.badges.open')}
                    </Text>
                  </Pressable>
                ) : null}
              </View>
            );
          })}
        </View>
      )}
    </Card>
  );
}
