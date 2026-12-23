import { useMutation, useQueryClient } from '@tanstack/react-query';
import { SymbolView, type SymbolViewProps } from 'expo-symbols';
import { useState } from 'react';
import { ActivityIndicator, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { useAnnounce } from '@/lib/a11y/use-announce';
import { walletEntriesKey, walletKey } from '@/lib/lessons/keys';
import { useFormatInstant } from '@/lib/calendar/use-format-instant';
import { pyk } from '@/lib/payouts/keys';
import { usePayoutRequests } from '@/lib/payouts/queries';
import { withdrawPayout } from '@/lib/payouts/requests';
import { canWithdraw, knownPayoutStatus, payoutFailReason, payoutRejectReason, payoutTone, summaryOf, timelineOf, type Step } from '@/lib/payouts/rules';
import type { Payout } from '@/lib/payouts/types';
import { closeWithdraw, withdrawOptions } from '@/lib/payouts/withdraw';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { useMoney } from '../fees/fee-ui';
import { Failure } from '../tutor-directory/states';
import { Button, SectionLabel, Sheet, Text } from '../ui';

import { Chip, PayoutProblem } from './parts';

/**
 * My payout requests: each with its state in plain words, a short timeline (asked, approved by platform finance, paid, or where it
 * stopped and why, with a reason from the closed lists of the API), the transfer reference once it is paid, and **Withdraw** while
 * the request is still only requested. The API decides again (409 once finance has taken it in) and its words are shown. The list is
 * the API's own (a tutor's own requests, newest first, a page at a time) and lives in memory only. A tutor never sees who at finance
 * acted: the API sends no staff id and none is shown.
 */
export function RequestsCard({ query }: { query: ReturnType<typeof usePayoutRequests> }) {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const items = query.data?.pages.flatMap((page) => page.items) ?? [];
  const retry = () => void query.refetch();
  return (
    <View style={{ gap: spacing[3] }}>
      <SectionLabel label={t('mobile.payouts.requests.title')} />
      <Text variant="callout" tone="muted">{t('mobile.payouts.requests.hint')}</Text>
      {query.isPending ? <ActivityIndicator color={colors.primary} accessibilityLabel={t('common.loading')} /> : null}
      {query.isError && !query.data ? <Failure error={query.error} fallback={t('mobile.payouts.requests.loadFailed')} onRetry={retry} /> : null}
      {query.isSuccess && items.length === 0 ? <Text tone="muted">{t('mobile.payouts.requests.empty')}</Text> : null}
      <View style={{ gap: spacing[4] }}>
        {items.map((payout) => (
          <PayoutRow key={payout.id} payout={payout} />
        ))}
      </View>
      {query.isError && query.data ? <Failure error={query.error} fallback={t('mobile.payouts.requests.loadFailed')} onRetry={() => void query.fetchNextPage()} /> : null}
      {query.hasNextPage && !query.isError ? <Button fullWidth={false} variant="ghost" label={t('mobile.tutorDirectory.more')} loading={query.isFetchingNextPage} onPress={() => void query.fetchNextPage()} /> : null}
    </View>
  );
}

function PayoutRow({ payout }: { payout: Payout }) {
  const t = useTranslations();
  const { colors, radiusRoles, spacing } = useAppTheme();
  const money = useMoney();
  const formatInstant = useFormatInstant();
  const status = knownPayoutStatus(payout.status);
  // After a withdrawal the row loses its Withdraw button: the change is said, not left for the person to find.
  const [settled, setSettled] = useState(false);
  useAnnounce(settled ? t('mobile.payouts.withdraw.done') : null);
  const reason = status === 'REJECTED' ? t(`mobile.payouts.rejectReason.${payoutRejectReason(payout.rejectReasonCode)}`) : status === 'FAILED' ? t(`mobile.payouts.failReason.${payoutFailReason(payout.failReasonCode)}`) : null;
  const amount = money(payout.amountMinor ?? 0, payout.currencyCode ?? '');
  const asked = payout.requestedAt ? t('mobile.payouts.requests.asked', { when: formatInstant(payout.requestedAt) }) : '';
  const to = t('mobile.payouts.requests.to', { method: payout.methodName ?? '', last: payout.accountMasked ?? '' });
  return (
    <View accessible={false} style={{ gap: spacing[2], padding: spacing[4], borderRadius: radiusRoles.card, borderWidth: 1, borderColor: colors.border, backgroundColor: colors.card }}>
      <View style={{ flexDirection: 'row', justifyContent: 'space-between', alignItems: 'flex-start', gap: spacing[3] }}>
        <View style={{ flex: 1 }}>
          <Text variant="heading">{amount}</Text>
          <Text variant="caption">{[to, asked].filter(Boolean).join(' · ')}</Text>
        </View>
        <Chip label={t(`mobile.payouts.status.${status}`)} tone={payoutTone(status)} />
      </View>
      <Text>{t(`mobile.payouts.summary.${summaryOf(payout)}`)}</Text>
      {reason ? <Text variant="label">{reason}</Text> : null}
      {status === 'PAID' && payout.transferReference ? <Text variant="caption">{t('mobile.payouts.requests.reference', { reference: payout.transferReference })}</Text> : null}
      <Timeline steps={timelineOf(payout)} />
      {canWithdraw(payout) ? <Withdraw payout={payout} amount={amount} onSettled={() => setSettled(true)} /> : null}
    </View>
  );
}

const STEP_ICON: Record<Step['state'], { ios: string; android: string }> = {
  done: { ios: 'checkmark.circle.fill', android: 'check_circle' },
  current: { ios: 'circle.dotted', android: 'pending' },
  todo: { ios: 'circle', android: 'radio_button_unchecked' },
  stopped: { ios: 'xmark.circle.fill', android: 'cancel' },
};

/** The steps as a list: the meaning is in the words (and the state is spoken), the icon and colour only help. */
function Timeline({ steps }: { steps: Step[] }) {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const formatInstant = useFormatInstant();
  return (
    <View accessibilityLabel={t('mobile.payouts.timeline.label')} style={{ gap: spacing[1] }}>
      {steps.map((step) => {
        const label = t(`mobile.payouts.timeline.${step.key}`);
        const when = step.at ? formatInstant(step.at) : '';
        const color = step.state === 'stopped' ? colors.destructive : step.state === 'done' ? colors.brand : colors.mutedForeground;
        return (
          <View key={step.key} accessible accessibilityLabel={[label, t(`mobile.payouts.timeline.state.${step.state}`), when].filter(Boolean).join(', ')} style={{ flexDirection: 'row', alignItems: 'center', gap: spacing[2], minHeight: 28 }}>
            <SymbolView name={STEP_ICON[step.state] as SymbolViewProps['name']} size={18} tintColor={color} accessible={false} />
            <Text variant="caption" dense style={{ color: step.state === 'todo' ? colors.mutedForeground : colors.foreground, flexShrink: 1 }}>
              {when ? `${label} · ${when}` : label}
            </Text>
          </View>
        );
      })}
    </View>
  );
}

function Withdraw({ payout, amount, onSettled }: { payout: Payout; amount: string; onSettled: () => void }) {
  const t = useTranslations();
  const client = useQueryClient();
  const [open, setOpen] = useState(false);
  const refresh = () =>
    Promise.all([client.invalidateQueries({ queryKey: pyk.requests }), client.invalidateQueries({ queryKey: pyk.terms }), client.invalidateQueries({ queryKey: walletKey }), client.invalidateQueries({ queryKey: walletEntriesKey })]);
  const withdraw = useMutation(
    withdrawOptions(() => withdrawPayout(payout.id ?? ''), {
      close: () => setOpen(false),
      refresh: async () => {
        onSettled();
        await refresh();
      },
    }),
  );
  return (
    <>
      <Button variant="secondary" fullWidth={false} label={t('mobile.payouts.withdraw.button')} onPress={() => setOpen(true)} />
      {open ? (
        <Sheet visible title={t('mobile.payouts.withdraw.title')} onClose={() => void closeWithdraw({ failed: withdraw.isError, reset: withdraw.reset, close: () => setOpen(false), refresh })}>
          <Text>{t('mobile.payouts.withdraw.body', { amount })}</Text>
          {withdraw.isError ? <PayoutProblem error={withdraw.error} fallback={t('mobile.payouts.withdraw.failed')} /> : null}
          <Button label={t('mobile.payouts.withdraw.confirm')} loading={withdraw.isPending} disabled={withdraw.isPending} onPress={() => withdraw.mutate()} />
          <Button variant="secondary" label={t('common.close')} onPress={() => void closeWithdraw({ failed: withdraw.isError, reset: withdraw.reset, close: () => setOpen(false), refresh })} />
        </Sheet>
      ) : null}
    </>
  );
}
