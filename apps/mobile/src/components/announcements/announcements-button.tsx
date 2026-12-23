import { router, type Href } from 'expo-router';
import { SymbolView } from 'expo-symbols';
import { Pressable } from 'react-native';
import { useTranslations } from 'use-intl';

import { badgeCount } from '@/lib/announcements/inbox';
import { useAnnouncementSummary } from '@/lib/announcements/queries';
import { badgeLabel } from '@/lib/notifications/cache';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { CountBadge } from '../ui';

/**
 * The entry to the announcements inbox, next to the notification bell on every tab: a megaphone with the count of unread
 * announcements or of those that wait for a confirmation (the larger of the two; the screen shows both). Counts only.
 */
export function AnnouncementsButton({ onBand = false }: { onBand?: boolean } = {}) {
  const t = useTranslations();
  const { colors, radiusRoles, controlHeights } = useAppTheme();
  const { data } = useAnnouncementSummary();
  const count = badgeCount(data);
  const label = badgeLabel(count);
  const accessibilityLabel = data && (data.unread > 0 || data.needingAcknowledgement > 0)
    ? t('mobile.announcements.entryAttention', { unread: data.unread, needsAck: data.needingAcknowledgement })
    : t('mobile.announcements.entry');

  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={accessibilityLabel}
      onPress={() => router.push('/announcements' as Href)}
      hitSlop={4}
      style={({ pressed }) => ({
        width: controlHeights.default,
        height: controlHeights.default,
        alignItems: 'center',
        justifyContent: 'center',
        borderRadius: radiusRoles.control,
        backgroundColor: onBand ? (pressed ? 'rgba(255,255,255,0.32)' : 'rgba(255,255,255,0.2)') : pressed ? colors.pressed : colors.raised,
      })}>
      <SymbolView name={{ ios: 'megaphone.fill', android: 'campaign', web: 'campaign' }} size={24} tintColor={onBand ? colors.primaryForeground : colors.brand} />
      {label ? <CountBadge label={label} style={{ position: 'absolute', top: -4, end: -4 }} /> : null}
    </Pressable>
  );
}
