import { router, type Href } from 'expo-router';
import { SymbolView } from 'expo-symbols';
import { Pressable } from 'react-native';
import { useTranslations } from 'use-intl';

import { badgeLabel } from '@/lib/notifications/cache';
import { useUnreadCount } from '@/lib/notifications/queries';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { CountBadge } from './ui';

/** Bell with the unread count; opens the notification inbox. A round 44 pt button on the soft brand fill. */
export function NotificationBell() {
  const t = useTranslations();
  const { colors, minTouchTarget } = useAppTheme();
  const { data } = useUnreadCount();
  const label = badgeLabel(data);

  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={label ? t('mobile.notifications.bellLabelUnread', { count: data ?? 0 }) : t('mobile.notifications.bellLabel')}
      onPress={() => router.push('/notifications' as Href)}
      hitSlop={4}
      style={({ pressed }) => ({
        width: minTouchTarget,
        height: minTouchTarget,
        alignItems: 'center',
        justifyContent: 'center',
        borderRadius: minTouchTarget / 2,
        backgroundColor: pressed ? colors.pressed : colors.secondary,
      })}>
      <SymbolView name={{ ios: 'bell.fill', android: 'notifications', web: 'notifications' }} size={22} tintColor={colors.brand} />
      {label ? <CountBadge label={label} style={{ position: 'absolute', top: -4, end: -4 }} /> : null}
    </Pressable>
  );
}
