import { View } from 'react-native';
import { useTranslations } from 'use-intl';

import { ScreenBand } from '@/components/band';
import { TutorAreaTabs } from '@/components/lessons/tutor-area-tabs';
import { TutorWalletView } from '@/components/lessons/tutor-wallet-view';
import { TutorGate } from '@/components/tutor-services/tutor-gate';
import { Screen } from '@/components/ui';
import { useAppTheme } from '@/lib/theme/theme-provider';

/** "Wallet": the tutor's balances per currency, the payout screens (request, requests, accounts: M49p) and the ledger (`GET /tutoring/wallet`). */
export default function TutorWallet() {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  return (
    <Screen scroll edges={['bottom']} contentStyle={{ gap: spacing[4] }}>
      <TutorGate>
        {() => (
          <View style={{ gap: spacing[4] }}>
            <ScreenBand title={t('mobile.tutorServices.title')} subtitle={t('mobile.lessons.wallet.subtitle')} icon={{ ios: 'creditcard.fill', android: 'account_balance_wallet' }} />
            <TutorAreaTabs active="wallet" />
            <TutorWalletView />
          </View>
        )}
      </TutorGate>
    </Screen>
  );
}
