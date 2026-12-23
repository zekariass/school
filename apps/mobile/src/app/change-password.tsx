import { router } from 'expo-router';
import { useTranslations } from 'use-intl';

import { ChangePasswordForm } from '@/components/account/change-password-form';
import { Screen, Text } from '@/components/ui';
import { useMe } from '@/lib/auth/use-me';
import { useAppTheme } from '@/lib/theme/theme-provider';

/** Settings → Password: set a first password (no current one asked) or change it. Needs a connection. */
export default function ChangePasswordScreen() {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const me = useMe();
  const hasPassword = me.data?.hasPassword === true;
  return (
    <Screen scroll edges={['bottom']} contentStyle={{ gap: spacing[4] }}>
      <Text tone="muted">{hasPassword ? t('account.password.changeBody') : t('account.password.setBody')}</Text>
        {/* Keyed so the form starts over if the profile answers after it opened. */}
        <ChangePasswordForm
          key={hasPassword ? 'change' : 'set'}
          hasPassword={hasPassword}
          submitLabel={hasPassword ? t('account.password.changeSubmit') : t('account.password.setSubmit')}
          onDone={() => {
            void me.refetch();
            if (router.canGoBack()) router.back();
          }}
        />
    </Screen>
  );
}
