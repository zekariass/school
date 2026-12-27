import { SymbolView } from 'expo-symbols';
import { View } from 'react-native';
import { useTranslations } from 'use-intl';

import { usePushPermission, usePushPromptDismissed } from '@/lib/notifications/use-push';
import { shouldShowPushCard } from '@/lib/notifications/push-registration';
import { useSession } from '@/lib/session/session-provider';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Button, Text } from './ui';

/**
 * Explains why the app wants to send notifications before the operating system asks. Shown on the
 * home screens to a signed-in user who has not been asked yet; "Not now" hides it for good (it
 * stays reachable in Settings). Nothing here runs at launch.
 */
export function PushPromptCard() {
  const t = useTranslations();
  const { colors, radiusRoles, spacing } = useAppTheme();
  const { status, preview } = useSession();
  const { permission, ask, available } = usePushPermission();
  const { dismissed, dismiss } = usePushPromptDismissed();

  if (!shouldShowPushCard({ signedIn: status === 'signedIn', preview, permission, dismissed, available })) return null;
  return (
    <View
      accessibilityRole="summary"
      style={{ gap: spacing[3], padding: spacing[4], borderRadius: radiusRoles.card, borderWidth: 1, borderColor: colors.primary, backgroundColor: colors.primarySoft }}>
      <View style={{ flexDirection: 'row', gap: spacing[3] }}>
        <View
          accessibilityElementsHidden
          importantForAccessibility="no-hide-descendants"
          style={{ width: 40, height: 40, borderRadius: radiusRoles.control, alignItems: 'center', justifyContent: 'center', backgroundColor: colors.primary }}>
          <SymbolView name={{ ios: 'bell.badge.fill', android: 'notifications_active', web: 'notifications_active' }} size={22} tintColor={colors.primaryForeground} />
        </View>
        <View style={{ flex: 1, gap: spacing[1] }}>
          <Text variant="heading">{t('mobile.push.cardTitle')}</Text>
          <Text variant="callout" tone="muted">
            {t('mobile.push.cardBody')}
          </Text>
        </View>
      </View>
      <View style={{ flexDirection: 'row', flexWrap: 'wrap', gap: spacing[2] }}>
        <Button size="medium" fullWidth={false} label={t('mobile.push.cardAllow')} onPress={() => void ask()} />
        <Button size="medium" fullWidth={false} variant="secondary" label={t('mobile.push.cardLater')} onPress={dismiss} />
      </View>
    </View>
  );
}
