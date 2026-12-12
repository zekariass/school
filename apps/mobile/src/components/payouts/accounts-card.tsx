import { useMutation, useQueryClient } from '@tanstack/react-query';
import { allowScreenCaptureAsync, preventScreenCaptureAsync } from 'expo-screen-capture';
import { useEffect, useMemo, useState } from 'react';
import { ActivityIndicator, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { ACCOUNT_CAPTURE_KEY, createCaptureLock } from '@/lib/payouts/capture';
import { pyk } from '@/lib/payouts/keys';
import { usePayoutAccounts } from '@/lib/payouts/queries';
import { removePayoutAccount } from '@/lib/payouts/requests';
import { accountRejectReason, accountTone, knownAccountStatus, listedAccounts } from '@/lib/payouts/rules';
import type { PayoutAccount } from '@/lib/payouts/types';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Failure } from '../tutor-directory/states';
import { Button, Card, Sheet, Text } from '../ui';

import { AccountSheet } from './account-sheet';
import { Chip, PayoutProblem } from './parts';

/**
 * The tutor's payout accounts: the bank or wallet, the holder, the number **masked** (the API never sends it again, and the phone
 * has no way to show more), and what the status means in words. A new account waits for platform finance to check it; only a
 * verified one can receive a payout. Remove asks first (the API refuses while a payout to the account is open and says so).
 */
export function AccountsCard() {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const [adding, setAdding] = useState(false);
  const [unprotected, setUnprotected] = useState(false);
  const lock = useMemo(() => createCaptureLock({ prevent: preventScreenCaptureAsync, allow: allowScreenCaptureAsync }, ACCOUNT_CAPTURE_KEY), []);
  // Given back when the card goes away (the sheet goes with it).
  useEffect(() => {
    lock.revive();
    return () => void lock.dispose();
  }, [lock]);
  // Protection is on BEFORE the sheet is mounted (an Android Modal copies the window flag only when it is created); if it cannot be turned on the sheet does not open.
  const open = async () => {
    setUnprotected(false);
    if (await lock.acquire()) setAdding(true);
    else setUnprotected(true);
  };
  const close = () => {
    setAdding(false);
    void lock.release();
  };
  const query = usePayoutAccounts();
  const accounts = listedAccounts(query.data ?? []);
  const add = <Button label={t('mobile.payouts.accounts.add')} fullWidth={false} onPress={() => void open()} />;
  return (
    <Card>
      <Text variant="heading">{t('mobile.payouts.accounts.title')}</Text>
      <Text variant="caption">{t('mobile.payouts.accounts.hint')}</Text>
      {query.isPending ? <ActivityIndicator color={colors.primary} accessibilityLabel={t('common.loading')} /> : null}
      {query.isError && !query.data ? <Failure error={query.error} fallback={t('mobile.payouts.accounts.loadFailed')} onRetry={() => void query.refetch()} /> : null}
      {query.isSuccess && accounts.length === 0 ? <Text tone="muted">{t('mobile.payouts.accounts.empty')}</Text> : null}
      <View style={{ gap: spacing[4] }}>
        {accounts.map((account) => (
          <AccountRow key={account.id} account={account} />
        ))}
      </View>
      {query.isSuccess ? add : null}
      {unprotected ? (
        <Text variant="caption" tone="destructive" accessibilityRole="alert" accessibilityLiveRegion="polite">
          {t('mobile.payouts.accounts.unprotected')}
        </Text>
      ) : null}
      {adding ? <AccountSheet onClose={close} /> : null}
    </Card>
  );
}

function AccountRow({ account }: { account: PayoutAccount }) {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const client = useQueryClient();
  const [confirming, setConfirming] = useState(false);
  const status = knownAccountStatus(account.status);
  const remove = useMutation({
    gcTime: 0,
    retry: false,
    networkMode: 'always',
    mutationFn: () => removePayoutAccount(account.id ?? ''),
    onSuccess: async () => {
      setConfirming(false);
      await client.invalidateQueries({ queryKey: pyk.accounts });
      await client.invalidateQueries({ queryKey: pyk.terms });
    },
  });
  const close = () => {
    remove.reset();
    setConfirming(false);
  };
  const meaning = `${t(`mobile.payouts.accountStatus.${status}.meaning`)}${status === 'REJECTED' ? ` ${t(`mobile.payouts.accountReject.${accountRejectReason(account.rejectReasonCode)}`)}` : ''}`;
  return (
    <View style={{ gap: spacing[2], paddingBottom: spacing[3], borderBottomWidth: 1, borderBottomColor: colors.border }}>
      <View style={{ flexDirection: 'row', justifyContent: 'space-between', alignItems: 'flex-start', gap: spacing[3] }}>
        <View style={{ flex: 1 }} accessible accessibilityLabel={[account.methodName, account.accountMasked, account.holderName].filter(Boolean).join(', ')}>
          <Text variant="label">{`${account.methodName ?? ''} ${account.accountMasked ?? ''}`.trim()}</Text>
          {account.holderName ? <Text variant="caption">{account.holderName}</Text> : null}
        </View>
        <Chip label={t(`mobile.payouts.accountStatus.${status}.label`)} tone={accountTone(status)} />
      </View>
      <Text>{meaning}</Text>
      <Button variant="ghost" fullWidth={false} label={t('mobile.payouts.accounts.remove')} accessibilityLabel={`${t('mobile.payouts.accounts.remove')}: ${account.methodName ?? ''} ${account.accountMasked ?? ''}`.trim()} onPress={() => setConfirming(true)} />
      {confirming ? (
        <Sheet visible title={t('mobile.payouts.accounts.removeTitle')} onClose={close}>
          <Text>{t('mobile.payouts.accounts.removeBody', { method: account.methodName ?? '', last: account.accountMasked ?? '' })}</Text>
          {remove.isError ? <PayoutProblem error={remove.error} fallback={t('mobile.payouts.accounts.removeFailed')} /> : null}
          <Button variant="destructive" label={t('mobile.payouts.accounts.removeConfirm')} loading={remove.isPending} disabled={remove.isPending} onPress={() => remove.mutate()} />
          <Button variant="ghost" label={t('common.cancel')} onPress={close} />
        </Sheet>
      ) : null}
    </View>
  );
}
