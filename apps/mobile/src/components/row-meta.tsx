import { SymbolView } from 'expo-symbols';
import { View } from 'react-native';

import { useAppTheme } from '@/lib/theme/theme-provider';

import { CountBadge, Text } from './ui';

/**
 * Time, unread dot and count at the end of a row. An unread conversation shows a dot in the brand colour beside the time and the
 * count under it (the row itself keeps its plain border). At large text sizes the block moves onto its own line under the name
 * and preview (`large`), so the time never squeezes them.
 */
export function RowMeta({ when, unread, muted = false, large }: { when: string; unread: string | null | undefined; muted?: boolean; large: boolean }) {
  const { colors } = useAppTheme();
  const dot = unread ? <View style={{ width: 8, height: 8, borderRadius: 4, backgroundColor: muted ? colors.mutedForeground : colors.primary }} /> : null;
  return (
    <View
      style={
        large
          ? { width: '100%', flexDirection: 'row', alignItems: 'center', flexWrap: 'wrap', gap: 8 }
          : { alignItems: 'flex-end', gap: 6, flexShrink: 0, maxWidth: '45%' }
      }>
      <View style={{ flexDirection: 'row', alignItems: 'center', gap: 6, flexShrink: 1 }}>
        {dot}
        <Text variant="caption" numberOfLines={large ? undefined : 1} style={{ flexShrink: 1 }}>
          {when}
        </Text>
      </View>
      <View style={{ flexDirection: 'row', alignItems: 'center', gap: 6 }}>
        {muted ? <SymbolView name={{ ios: 'bell.slash.fill', android: 'notifications_off', web: 'notifications_off' }} size={14} tintColor={colors.mutedForeground} /> : null}
        {unread ? <CountBadge label={unread} tone={muted ? 'muted' : 'primary'} /> : null}
      </View>
    </View>
  );
}
