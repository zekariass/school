import { SymbolView } from 'expo-symbols';
import { useState } from 'react';
import { View } from 'react-native';
import { useTranslations } from 'use-intl';

import { useSession } from '@/lib/session/session-provider';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Button, Screen, Text } from './ui';

/**
 * Shown instead of the routes when a refresh token is stored but the API cannot be
 * reached at launch. The token is kept: "Try again" restores the session once we are online.
 */
export function RestoreOfflineScreen() {
  const t = useTranslations();
  const { colors, radiusRoles, spacing } = useAppTheme();
  const { retryRestore, signOut } = useSession();
  const [retrying, setRetrying] = useState(false);

  async function retry() {
    setRetrying(true);
    try {
      await retryRestore();
    } finally {
      setRetrying(false);
    }
  }

  return (
    <Screen edges={['top', 'bottom']} contentStyle={{ justifyContent: 'center', gap: spacing[4] }}>
      <View
        accessibilityElementsHidden
        importantForAccessibility="no-hide-descendants"
        style={{ width: 72, height: 72, borderRadius: radiusRoles.control, alignItems: 'center', justifyContent: 'center', backgroundColor: colors.warningSoft }}>
        <SymbolView name={{ ios: 'wifi.slash', android: 'wifi_off', web: 'wifi_off' }} size={36} tintColor={colors.warning} />
      </View>
      <View style={{ gap: spacing[2] }}>
        <Text variant="title">{t('mobile.offline.title')}</Text>
        <Text variant="callout" tone="muted">
          {t('mobile.offline.body')}
        </Text>
      </View>
      <View style={{ gap: spacing[3] }}>
        <Button label={t('common.retry')} onPress={retry} loading={retrying} />
        <Button variant="secondary" label={t('auth.signOut')} onPress={() => signOut()} disabled={retrying} />
      </View>
    </Screen>
  );
}
