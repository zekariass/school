import { ActivityIndicator, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { useWallet, useWalletEntries } from '@/lib/lessons/queries';
import { entrySign, knownEntryType, walletIsEmpty } from '@/lib/lessons/rules';
import type { WalletBalance, WalletEntry } from '@/lib/lessons/types';
import { useFormatInstant } from '@/lib/calendar/use-format-instant';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { useMoney } from '../fees/fee-ui';
import { PayoutsPanel } from '../payouts/payouts-panel';
import { Failure, NeedsConnection } from '../tutor-directory/states';
import { Button, Card, EmptyState, Text } from '../ui';

/**
 * The tutor's wallet: per currency pending (completed lessons inside the dispute window), available, the platform's commission and
 * the payouts so far, and the ledger newest first (a page at a time). Every number is the API's, written with the record's own
 * currency; nothing is added or subtracted here. Below the balances: the payout screens (M49p, `components/payouts`), then the ledger.
 */
export function TutorWalletView() {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const wallet = useWallet();
  const retry = () => void wallet.refetch();
  if (wallet.isError && !wallet.data) return <Failure error={wallet.error} fallback={t('mobile.lessons.wallet.loadFailed')} onRetry={retry} />;
  if (!wallet.data) return wallet.fetchStatus === 'paused' ? <NeedsConnection onRetry={retry} /> : <ActivityIndicator color={colors.primary} />;
  const balances = wallet.data.balances ?? [];
  return (
    <View style={{ gap: spacing[4] }}>
      {walletIsEmpty(balances) ? (
        <EmptyState icon={{ ios: 'creditcard', android: 'account_balance_wallet' }} title={t('mobile.lessons.wallet.emptyTitle')} body={t('mobile.lessons.wallet.emptyBody')} />
      ) : (
        balances.map((balance) => <Balance key={balance.currencyCode} balance={balance} />)
      )}
      <PayoutsPanel />
      <Ledger />
    </View>
  );
}

function Balance({ balance }: { balance: WalletBalance }) {
  const t = useTranslations();
  const money = useMoney();
  const currency = balance.currencyCode;
  if (!currency) return null;
  const line = (label: string, minor: number | undefined) => (
    <View style={{ flexDirection: 'row', justifyContent: 'space-between', gap: 12 }}>
      <Text style={{ flex: 1 }}>{label}</Text>
      <Text variant="label">{money(minor ?? 0, currency)}</Text>
    </View>
  );
  return (
    <Card accessibilityLabel={`${t('mobile.lessons.wallet.balance')} ${currency}`}>
      <Text variant="heading">{currency}</Text>
      {line(t('mobile.lessons.wallet.available'), balance.availableMinor)}
      {line(t('mobile.lessons.wallet.pending'), balance.pendingMinor)}
      {line(t('mobile.lessons.wallet.commission'), balance.commissionTotalMinor)}
      {line(t('mobile.lessons.wallet.payouts'), balance.payoutsTotalMinor)}
    </Card>
  );
}

function Ledger() {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const entries = useWalletEntries();
  const retry = () => void entries.refetch();
  if (entries.isError && !entries.data) return <Failure error={entries.error} fallback={t('mobile.lessons.wallet.ledgerFailed')} onRetry={retry} />;
  if (!entries.data) return entries.fetchStatus === 'paused' ? <NeedsConnection onRetry={retry} /> : <ActivityIndicator color={colors.primary} />;
  const rows = entries.data.pages.flatMap((page) => page.items);
  if (rows.length === 0) return <Text tone="muted">{t('mobile.lessons.wallet.ledgerEmpty')}</Text>;
  return (
    <View accessibilityLabel={t('mobile.lessons.wallet.ledger')} style={{ gap: spacing[2] }}>
      <Text variant="heading">{t('mobile.lessons.wallet.ledger')}</Text>
      {rows.map((entry) => (
        <EntryRow key={entry.id} entry={entry} border={colors.border} />
      ))}
      {entries.isError ? <Failure error={entries.error} fallback={t('mobile.lessons.wallet.ledgerFailed')} onRetry={() => void entries.fetchNextPage()} /> : null}
      {entries.hasNextPage && !entries.isError ? <Button fullWidth={false} variant="ghost" label={t('mobile.tutorDirectory.more')} loading={entries.isFetchingNextPage} onPress={() => void entries.fetchNextPage()} /> : null}
    </View>
  );
}

function EntryRow({ entry, border }: { entry: WalletEntry; border: string }) {
  const t = useTranslations();
  const money = useMoney();
  const formatInstant = useFormatInstant();
  const type = knownEntryType(entry.entryType);
  const sign = entrySign(entry.entryType);
  const amount = entry.amountMinor !== undefined && entry.currencyCode ? `${sign}${money(entry.amountMinor, entry.currencyCode)}` : '';
  const when = entry.createdAt ? formatInstant(entry.createdAt) : '';
  return (
    <View accessible accessibilityLabel={[t(`mobile.lessons.wallet.entry.${type}`), amount, when].filter(Boolean).join(', ')} style={{ flexDirection: 'row', justifyContent: 'space-between', gap: 12, paddingVertical: 8, borderBottomWidth: 1, borderBottomColor: border }}>
      <View style={{ flex: 1 }}>
        <Text>{t(`mobile.lessons.wallet.entry.${type}`)}</Text>
        {when ? <Text variant="caption">{when}</Text> : null}
      </View>
      <Text variant="label">{amount}</Text>
    </View>
  );
}
