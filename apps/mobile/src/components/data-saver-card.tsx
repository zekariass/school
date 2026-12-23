import { Pressable, Switch, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { usePreferences } from '@/lib/preferences/preferences-provider';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Text } from './ui';

/**
 * Settings > Data saver (M14c): one switch for this phone. The whole row is the touch target and one screen-reader element
 * ("Data saver, switch, on"); the native switch inside only draws the state.
 */
export function DataSaverCard() {
  const t = useTranslations();
  const { colors, radiusRoles, borderWidths, spacing, minTouchTarget } = useAppTheme();
  const { dataSaver, setDataSaver } = usePreferences();
  return (
    <Pressable
      accessibilityRole="switch"
      accessibilityLabel={t('mobile.dataSaver.title')}
      accessibilityHint={t('mobile.dataSaver.hint')}
      accessibilityState={{ checked: dataSaver }}
      onPress={() => setDataSaver(!dataSaver)}
      style={{
        flexDirection: 'row',
        alignItems: 'center',
        gap: spacing[3],
        minHeight: minTouchTarget + 4,
        padding: spacing[4],
        borderRadius: radiusRoles.card,
        borderWidth: borderWidths.hairline,
        borderColor: colors.border,
        backgroundColor: colors.card,
      }}>
      <View style={{ flex: 1, gap: spacing[1] }}>
        <Text variant="label">{t('mobile.dataSaver.title')}</Text>
        <Text variant="caption">{t('mobile.dataSaver.hint')}</Text>
      </View>
      <View pointerEvents="none" accessibilityElementsHidden importantForAccessibility="no-hide-descendants">
        <Switch accessibilityLabel={t('mobile.dataSaver.title')} value={dataSaver} trackColor={{ true: colors.primary, false: colors.border }} />
      </View>
    </Pressable>
  );
}
