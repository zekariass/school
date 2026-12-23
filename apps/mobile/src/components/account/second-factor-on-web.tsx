import { Modal } from 'react-native';
import { useTranslations } from 'use-intl';

import { AuthHero } from '@/components/auth/auth-hero';
import { Button, Card, Screen, Text } from '@/components/ui';
import { useSession } from '@/lib/session/session-provider';
import { useReduceMotion } from '@/lib/use-reduce-motion';
import { useAppTheme } from '@/lib/theme/theme-provider';

/**
 * Covers the whole app while `GET /me.secondFactor` says the person's role needs a second factor that is not set up (U-51). Until
 * it is, the API refuses every other call (`mfa.enrolment_required`). Setting it up happens on the web (the phone does not show a
 * secret or recovery codes); after that the person signs in again here and answers the second step. Signing out is always offered.
 */
export function SecondFactorOnWeb({ visible }: { visible: boolean }) {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const { signOut } = useSession();
  const reduceMotion = useReduceMotion();
  return (
    <Modal visible={visible} animationType={reduceMotion ? 'none' : 'slide'} presentationStyle="fullScreen" onRequestClose={() => undefined}>
      <Screen scroll edges={['top', 'bottom']} contentStyle={{ gap: spacing[4] }}>
        <AuthHero
          title={t('secondFactor.gate.enrolTitle')}
          subtitle={t('secondFactor.gate.enrolBody')}
          icon={{ ios: 'lock.shield.fill', android: 'security', web: 'security' }}
        />
        <Card>
          <Text>{t('secondFactor.gate.onWeb')}</Text>
        </Card>
        <Button label={t('secondFactor.gate.signOut')} onPress={() => void signOut()} />
      </Screen>
    </Modal>
  );
}
