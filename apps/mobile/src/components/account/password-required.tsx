import { Modal } from 'react-native';
import { useTranslations } from 'use-intl';

import { AuthHero } from '@/components/auth/auth-hero';
import { Button, Card, Screen } from '@/components/ui';
import { useSession } from '@/lib/session/session-provider';
import { useReduceMotion } from '@/lib/use-reduce-motion';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { ChangePasswordForm } from './change-password-form';

/**
 * Covers the whole app while `GET /me.mustChangePassword` is true: an administrator chose this person's password (U-13) and they
 * choose their own before anything else. A full-screen modal, so the screens behind it cannot be reached (also not with the
 * Android back button or a screen reader); while the platform enforces the change, the API refuses them anyway. Signing out is
 * always offered.
 */
export function PasswordRequired({ visible }: { visible: boolean }) {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const { passwordChanged, signOut } = useSession();
  const reduceMotion = useReduceMotion();
  return (
    <Modal visible={visible} animationType={reduceMotion ? 'none' : 'slide'} presentationStyle="fullScreen" onRequestClose={() => undefined}>
      <Screen scroll edges={['top', 'bottom']} contentStyle={{ gap: spacing[4] }}>
        <AuthHero
          title={t('account.password.requiredTitle')}
          subtitle={t('account.password.requiredBody')}
          icon={{ ios: 'key.fill', android: 'key', web: 'key' }}
        />
        <Card>
          <ChangePasswordForm hasPassword submitLabel={t('account.password.requiredSubmit')} onDone={passwordChanged} />
        </Card>
        <Button variant="ghost" label={t('account.password.signOut')} onPress={() => void signOut()} />
      </Screen>
    </Modal>
  );
}
