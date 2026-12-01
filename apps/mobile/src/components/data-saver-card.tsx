import { Pressable, Switch, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { usePreferences } from '@/lib/preferences/preferences-provider';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Card, Text } from './ui';

/**
 * Settings > Data saver (M14c): one switch for this phone. The whole row is the touch target and one screen-reader element
 * ("Data saver, switch, on"); the native switch inside only draws the state.
 */
export function DataSaverCard() {
  const t = useTranslations();
  const { colors, spacing, minTouchTarget } = useAppTheme();
  const { dataSaver, setDataSaver } = usePreferences();
  return (
    <Card>
      <Text variant="heading">{t('mobile.dataSaver.title')}</Text>
      <Pressable
        accessibilityRole="switch"
        accessibilityLabel={t('mobile.dataSaver.title')}
        accessibilityHint={t('mobile.dataSaver.hint')}
        accessibilityState={{ checked: dataSaver }}
        onPress={() => setDataSaver(!dataSaver)}
        style={{ flexDirection: 'row', alignItems: 'center', gap: spacing[3], minHeight: minTouchTarget + 4 }}>
        <Text variant="caption" style={{ flex: 1 }}>
          {t('mobile.dataSaver.hint')}
        </Text>
        <View pointerEvents="none" accessibilityElementsHidden importantForAccessibility="no-hide-descendants">
          <Switch accessibilityLabel={t('mobile.dataSaver.title')} value={dataSaver} trackColor={{ true: colors.primary, false: colors.border }} />
        </View>
      </Pressable>
    </Card>
  );
}
