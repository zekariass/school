import { router, type Href } from 'expo-router';
import { SymbolView } from 'expo-symbols';
import { Pressable } from 'react-native';
import { useTranslations } from 'use-intl';

import { badgeLabel } from '@/lib/notifications/cache';
import { useUnreadCount } from '@/lib/notifications/queries';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { CountBadge } from './ui';

/** Bell with the unread count; opens the notification inbox. A 48 pt button on the raised fill; `onBand` draws it bare and white for a header filled with the primary colour (the feed's header). */
export function NotificationBell({ onBand = false }: { onBand?: boolean } = {}) {
  const t = useTranslations();
  const { colors, radiusRoles, controlHeights } = useAppTheme();
  const { data } = useUnreadCount();
  const label = badgeLabel(data);

  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={label ? t('mobile.notifications.bellLabelUnread', { count: data ?? 0 }) : t('mobile.notifications.bellLabel')}
      onPress={() => router.push('/notifications' as Href)}
      hitSlop={4}
      style={({ pressed }) => ({
        width: controlHeights.default,
        height: controlHeights.default,
        alignItems: 'center',
        justifyContent: 'center',
        borderRadius: radiusRoles.control,
        backgroundColor: onBand ? (pressed ? 'rgba(255,255,255,0.32)' : 'rgba(255,255,255,0.2)') : pressed ? colors.pressed : colors.raised,
      })}>
      <SymbolView name={{ ios: 'bell.fill', android: 'notifications', web: 'notifications' }} size={24} tintColor={onBand ? colors.primaryForeground : colors.brand} />
      {label ? <CountBadge label={label} style={{ position: 'absolute', top: -4, end: -4 }} /> : null}
    </Pressable>
  );
}
