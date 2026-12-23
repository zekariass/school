import { router } from 'expo-router';
import { View } from 'react-native';
import { useTranslations } from 'use-intl';

import { StaffAttendanceButton } from '@/components/attendance/staff-entry';
import { ScreenBand } from '@/components/band';
import { PushPromptCard } from '@/components/push-prompt-card';
import { TabHeader } from '@/components/tab-header';
import { Button, ListGroup, ListRow, Screen, Text } from '@/components/ui';
import { initialsOf } from '@/lib/people/avatar';
import { useSession } from '@/lib/session/session-provider';
import { useAppTheme } from '@/lib/theme/theme-provider';

/**
 * Signed in, but the account has no teacher, parent or student role yet. Today that is
 * every administrator: their tools live on the web.
 */
export default function NoAppRoleScreen() {
  const t = useTranslations();
  const { colors, radiusRoles, borderWidths, spacing } = useAppTheme();
  const { profile, signOut } = useSession();
  const admin = profile?.accessKind === 'admin';

  return (
    <Screen scroll edges={['top', 'bottom']} contentStyle={{ gap: spacing[4] }}>
      <TabHeader />
      <PushPromptCard />
      <ScreenBand
        title={t(admin ? 'mobile.noAppRole.adminTitle' : 'mobile.noAppRole.noneTitle')}
        subtitle={t(admin ? 'mobile.noAppRole.adminBody' : 'mobile.noAppRole.noneBody')}
      />
      {profile ? (
        <View
          style={{
            flexDirection: 'row',
            alignItems: 'center',
            gap: spacing[3],
            padding: spacing[3],
            borderRadius: radiusRoles.card,
            borderWidth: borderWidths.hairline,
            borderColor: colors.border,
            backgroundColor: colors.card,
          }}
        >
          <View
            accessibilityElementsHidden
            importantForAccessibility="no-hide-descendants"
            style={{
              width: 56,
              height: 56,
              borderRadius: radiusRoles.control,
              alignItems: 'center',
              justifyContent: 'center',
              backgroundColor: colors.primarySoft,
            }}
          >
            <Text variant="heading" dense style={{ color: colors.brand }}>
              {initialsOf(profile.displayName, 2) || '?'}
            </Text>
          </View>
          <Text variant="label" selectable style={{ flex: 1 }}>
            {t('mobile.noAppRole.signedInAs', { name: profile.displayName })}
          </Text>
        </View>
      ) : null}
      <ListGroup>
        <StaffAttendanceButton asRow />
        <ListRow
          icon={{ ios: 'gearshape.fill', android: 'settings', web: 'settings' }}
          title={t('nav.settings')}
          onPress={() => router.push('/settings')}
        />
      </ListGroup>
      <Button variant="destructive" label={t('auth.signOut')} onPress={() => signOut()} />
    </Screen>
  );
}
