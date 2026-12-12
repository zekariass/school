import { View } from 'react-native';

import { usePayoutRequests } from '@/lib/payouts/queries';
import { openPayout } from '@/lib/payouts/rules';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { AccountsCard } from './accounts-card';
import { RequestCard } from './request-card';
import { RequestsCard } from './requests-card';

/**
 * The tutor's payouts inside the Wallet screen (M49p): Request a payout, My payout requests, Payout accounts. Nothing here moves
 * money: a payout is a transfer that platform finance makes by hand and records. The open request (the API allows one at a time) is
 * read from the first pages of the list the screen shows anyway; the API refuses a second one itself.
 */
export function PayoutsPanel() {
  const { spacing } = useAppTheme();
  const requests = usePayoutRequests();
  const items = requests.data?.pages.flatMap((page) => page.items) ?? [];
  return (
    <View style={{ gap: spacing[4] }}>
      <RequestCard open={openPayout(items)} openKnown={requests.isSuccess} openFailed={requests.isError} />
      <RequestsCard query={requests} />
      <AccountsCard />
    </View>
  );
}
