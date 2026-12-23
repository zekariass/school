import { useMutation, useQueryClient } from '@tanstack/react-query';
import { randomUUID } from 'expo-crypto';
import { useRef, useState } from 'react';
import { ActivityIndicator, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { ApiRequestError } from '@/lib/api-error';
import { currencyDigits } from '@/lib/fees/money';
import { useCurrencyUnits } from '@/lib/fees/queries';
import { walletEntriesKey, walletKey } from '@/lib/lessons/keys';
import { payoutAttemptAfter, payoutAttemptFor, type PayoutAttempt } from '@/lib/payouts/attempt';
import { pyk } from '@/lib/payouts/keys';
import { usePayoutAccounts, usePayoutTerms } from '@/lib/payouts/queries';
import { requestPayout } from '@/lib/payouts/requests';
import { parseAmount, requestBody, requestState, verifiedAccounts } from '@/lib/payouts/rules';
import type { Payout, PayoutCreate } from '@/lib/payouts/types';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { useMoney } from '../fees/fee-ui';
import { Failure } from '../tutor-directory/states';
import { ChoiceField } from '../tutor-directory/choice-field';
import { Button, Card, Text, TextField } from '../ui';

import { Chip, PayoutProblem } from './parts';

/**
 * Asks for a payout: an amount in the currency of the tutor's country (the only one payouts are made in), between the minimum
 * and what is available (both from `GET .../payout-terms`), to a verified account. It is offered only when it can work (no open
 * request, a verified account, enough money); the API checks everything again under its lock and its refusals are shown in its own
 * words, after which the figures are read again. The request carries an `Idempotency-Key` that is kept only while the same body is
 * retried after a lost answer, and the call is `networkMode: 'always'`: offline it fails at once and says so, it is never kept to be
 * replayed later against a balance that has moved.
 */
export function RequestCard({ open, openKnown, openFailed }: { open: Payout | undefined; openKnown: boolean; openFailed: boolean }) {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const client = useQueryClient();
  const money = useMoney();
  const units = useCurrencyUnits();
  const terms = usePayoutTerms();
  const accounts = usePayoutAccounts();
  const [accountId, setAccountId] = useState('');
  const [amount, setAmount] = useState('');
  const [submitted, setSubmitted] = useState(false);
  const [done, setDone] = useState(false);
  const attempt = useRef<PayoutAttempt | null>(null);

  const refresh = () =>
    Promise.all([client.invalidateQueries({ queryKey: pyk.terms }), client.invalidateQueries({ queryKey: pyk.requests }), client.invalidateQueries({ queryKey: walletKey }), client.invalidateQueries({ queryKey: walletEntriesKey })]);

  const ask = useMutation({
    gcTime: 0,
    retry: false,
    networkMode: 'always',
    mutationFn: async (body: PayoutCreate) => {
      const current = payoutAttemptFor(attempt.current, body, randomUUID);
      attempt.current = current;
      try {
        const created = await requestPayout(body, current.key);
        attempt.current = null;
        return created;
      } catch (error) {
        attempt.current = payoutAttemptAfter(current, { ok: false, status: error instanceof ApiRequestError ? error.status : undefined, code: error instanceof ApiRequestError ? error.problem?.code : undefined });
        throw error;
      }
    },
    onSuccess: async () => {
      setAmount('');
      setSubmitted(false);
      setDone(true);
      await refresh();
    },
    // The figures are read again after a refusal too: the balance or the account may have moved.
    onError: () => void refresh(),
  });

  const data = terms.data;
  const list = accounts.data ? verifiedAccounts(accounts.data) : [];
  const chosen = list.find((account) => account.id === accountId) ?? (list.length === 1 ? list[0] : undefined);
  const digits = data ? currencyDigits(data.currencyCode, units) : 2;
  const parsed = data ? parseAmount(amount, data, digits) : undefined;
  const problem = submitted && parsed && 'problem' in parsed ? parsed.problem : null;
  const state = data && accounts.data ? requestState({ terms: data, accounts: accounts.data, open }) : undefined;
  const figures = data ? { minimum: money(data.minimumMinor, data.currencyCode), available: money(data.availableMinor, data.currencyCode) } : { minimum: '', available: '' };
  const loading = terms.isPending || accounts.isPending || (!openKnown && !openFailed);
  // Without the list of requests the card cannot tell whether one is open: the form is not offered (the list below says what failed).
  const formAllowed = state === 'ready' && openKnown;
  const confirmLine =
    data && chosen && parsed && 'minor' in parsed ? t('mobile.payouts.request.confirm', { amount: money(parsed.minor, data.currencyCode), account: `${chosen.methodName ?? ''} ${chosen.accountMasked ?? ''}`.trim() }) : null;

  const submit = () => {
    setSubmitted(true);
    setDone(false);
    if (!data || !chosen?.id || !parsed || !('minor' in parsed) || ask.isPending) return;
    ask.mutate(requestBody({ accountId: chosen.id, minor: parsed.minor, terms: data }));
  };

  const fact = (label: string, value: string) => (
    <View accessible accessibilityLabel={`${label}: ${value}`} style={{ flexDirection: 'row', justifyContent: 'space-between', gap: spacing[3] }}>
      <Text style={{ flex: 1 }}>{label}</Text>
      <Text variant="label">{value}</Text>
    </View>
  );

  return (
    <Card>
      <Text variant="heading">{t('mobile.payouts.request.title')}</Text>
      <Text variant="callout" tone="muted">{t('mobile.payouts.request.hint')}</Text>
      {loading && !terms.isError && !accounts.isError ? <ActivityIndicator color={colors.primary} accessibilityLabel={t('common.loading')} /> : null}
      {terms.isError && !terms.data ? <Failure error={terms.error} fallback={t('mobile.payouts.request.loadFailed')} onRetry={() => void terms.refetch()} /> : null}
      {accounts.isError && !accounts.data ? <Failure error={accounts.error} fallback={t('mobile.payouts.accounts.loadFailed')} onRetry={() => void accounts.refetch()} /> : null}
      {data && state && state !== 'ready' ? (
        <Text accessibilityRole="summary" style={{ padding: spacing[3] }}>
          {t(`mobile.payouts.request.blocked.${state}`, figures)}
        </Text>
      ) : null}
      {open ? (
        <View style={{ flexDirection: 'row', alignItems: 'center', gap: spacing[2] }}>
          <Chip label={t('mobile.payouts.request.openChip')} tone="neutral" />
          <Text variant="label">{money(open.amountMinor ?? 0, open.currencyCode ?? data?.currencyCode ?? '')}</Text>
        </View>
      ) : null}
      {openFailed ? (
        <Text accessibilityRole="summary" style={{ padding: spacing[3] }}>
          {t('mobile.payouts.request.openUnknown')}
        </Text>
      ) : null}
      {data && formAllowed ? (
        <View style={{ gap: spacing[4] }}>
          <View style={{ gap: spacing[2] }}>
            {fact(t('mobile.payouts.request.currency'), data.currencyCode)}
            {fact(t('mobile.payouts.request.minimum'), figures.minimum)}
            {fact(t('mobile.payouts.request.available'), figures.available)}
          </View>
          {list.length === 1 ? (
            fact(t('mobile.payouts.request.account'), `${list[0]?.methodName ?? ''} ${list[0]?.accountMasked ?? ''}`.trim())
          ) : (
            <View style={{ gap: spacing[2] }}>
              <ChoiceField
                label={t('mobile.payouts.request.account')}
                noneLabel={t('mobile.payouts.request.accountChoose')}
                value={chosen?.id ?? ''}
                options={list.map((account) => ({ value: account.id ?? '', label: `${account.methodName ?? ''} ${account.accountMasked ?? ''}`.trim() }))}
                onChange={setAccountId}
              />
              {submitted && !chosen ? (
                <Text variant="caption" tone="destructive" accessibilityRole="alert">
                  {t('mobile.payouts.request.problem.accountRequired')}
                </Text>
              ) : null}
            </View>
          )}
          <TextField
            label={t('mobile.payouts.request.amount', { currency: data.currencyCode })}
            hint={t('mobile.payouts.request.amountHint', figures)}
            error={problem ? t(`mobile.payouts.request.problem.amount.${problem}`, figures) : undefined}
            value={amount}
            onChangeText={(value) => {
              setAmount(value);
              setDone(false);
            }}
            keyboardType="decimal-pad"
            autoComplete="off"
            autoCorrect={false}
            importantForAutofill="no"
            textContentType="none"
            maxLength={20}
          />
          {confirmLine ? (
            <Text variant="label" accessibilityLiveRegion="polite">
              {confirmLine}
            </Text>
          ) : null}
          <Button label={ask.isPending ? t('mobile.payouts.request.sending') : t('mobile.payouts.request.submit')} loading={ask.isPending} disabled={ask.isPending} onPress={submit} />
        </View>
      ) : null}
      {/* Outside the form: once the request is made the form goes (an open request exists) but the outcome stays readable. */}
      {ask.isError ? <PayoutProblem error={ask.error} fallback={t('mobile.payouts.request.failed')} /> : null}
      {done ? (
        <Text accessibilityRole="alert" accessibilityLiveRegion="polite" tone="primary">
          {t('mobile.payouts.request.done')}
        </Text>
      ) : null}
    </Card>
  );
}
