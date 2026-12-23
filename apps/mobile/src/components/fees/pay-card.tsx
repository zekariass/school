import { useIsFetching, useQueryClient } from '@tanstack/react-query';
import { router } from 'expo-router';
import { SymbolView, type SymbolViewProps } from 'expo-symbols';
import { useCallback, useEffect, useState } from 'react';
import { View } from 'react-native';
import { useTranslations } from 'use-intl';

import { useAnnounce } from '@/lib/a11y/use-announce';
import type { Payable } from '@/lib/fees/checkout';
import { invoiceKey } from '@/lib/fees/keys';
import { canOfferPay, invoiceTakesPayment, payableInstallments, startFailure } from '@/lib/fees/model';
import { pendingFor } from '@/lib/fees/pending';
import { useAwaitingReceipt, usePendingPayment, useRefreshFees, useWatchedReceipts } from '@/lib/fees/queries';
import { clearAwaiting, invoiceMoved, receiptAppeared } from '@/lib/fees/receipt-watch';
import type { Invoice } from '@/lib/fees/types';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Button, Card, Notice, Sheet, Text } from '../ui';

import { useMoney } from './fee-ui';
import { usePayFlow, type PayState } from './use-pay-flow';

/**
 * Paying an invoice in the app. "Pay securely" is offered only when the API says this guardian can pay (`canPay`) and the invoice
 * still asks for money; the amount is the invoice's, decided by the server, never sent from here. The payer confirms, the server
 * opens a checkout at the payment provider and the app opens the `https` address the API returned in the in-app browser. Nothing
 * on this card ever says a payment succeeded from the device: that is the status screen's job, from what the server confirmed.
 * After such a success the card offers no "Pay" until the invoice moved or its receipt appeared (`receipt-watch`).
 */
export function PayCard({ invoice }: { invoice: Invoice }) {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const money = useMoney();
  const client = useQueryClient();
  const refreshFees = useRefreshFees();
  const [choice, setChoice] = useState<Payable | null>(null);
  const pending = pendingFor(invoice.id, usePendingPayment());
  const marker = useAwaitingReceipt(invoice.id);
  const moved = !!marker && invoiceMoved(marker, invoice);
  const receipts = useWatchedReceipts(invoice.studentId, !!marker && !moved);
  const receipted = !!marker && receiptAppeared(marker, receipts.data);

  useEffect(() => {
    if (moved) clearAwaiting(invoice.id);
    else if (receipted) {
      // The receipt is there: read the invoice as it is now before anything is offered again.
      void client
        .refetchQueries({ queryKey: invoiceKey(invoice.id), exact: true }, { throwOnError: true })
        .then(() => clearAwaiting(invoice.id))
        .catch(() => undefined);
    }
  }, [moved, receipted, invoice.id, client]);

  if (marker && !moved) {
    return (
      <Notice
        tone="success"
        accessibilityRole="alert"
        action={<Button size="dense" fullWidth={false} variant="ghost" label={t('family.fees.paymentReturn.checkAgain')} onPress={() => void refreshFees()} />}>
        {t('mobile.fees.pay.paidWaiting')}
      </Notice>
    );
  }
  if (!invoiceTakesPayment(invoice.status) || invoice.balanceMinor <= 0) return null;
  if (!canOfferPay(invoice) && !pending) return null;
  const instalments = payableInstallments(invoice);
  const balance = money(invoice.balanceMinor, invoice.currencyCode);

  // The confirmation opens on a fresh read of the invoice: what it says, and what is offered, is what the server says now.
  const ask = (next: Payable) => {
    setChoice(next);
    void client.refetchQueries({ queryKey: invoiceKey(invoice.id), exact: true });
  };
  const chosenInstalment = choice?.payableType === 'SCHOOL_INVOICE_INSTALLMENT' ? instalments.find((instalment) => instalment.id === choice.payableId) : undefined;
  const description = !choice || !canOfferPay(invoice)
    ? null
    : choice.payableType === 'SCHOOL_INVOICE'
      ? t('family.fees.pay.confirmInvoice', { number: invoice.number, amount: balance })
      : chosenInstalment
        ? t('family.fees.pay.confirmInstalment', { number: invoice.number, installment: chosenInstalment.number })
        : null;

  return (
    <Card style={{ borderWidth: 2, borderColor: colors.primary }}>
      {pending ? (
        <View style={{ gap: spacing[2] }}>
          <Text>{t('family.fees.pay.started')}</Text>
          <Button
            variant="secondary"
            label={t('family.fees.pay.checkStarted')}
            onPress={() => router.push({ pathname: '/fees/payment/[paymentId]', params: { paymentId: pending.paymentId, invoiceId: invoice.id } })}
          />
        </View>
      ) : null}
      {canOfferPay(invoice) ? (
        <>
          <Text variant="title2">{t('family.fees.pay.stillToPay', { amount: balance })}</Text>
          <Button label={t('mobile.fees.pay.button', { amount: balance })} onPress={() => ask({ payableType: 'SCHOOL_INVOICE', payableId: invoice.id })} />
          {instalments.map((instalment) => (
            <Button
              key={instalment.id}
              variant="secondary"
              label={t('family.fees.pay.instalmentButton', { number: instalment.number })}
              onPress={() => ask({ payableType: 'SCHOOL_INVOICE_INSTALLMENT', payableId: instalment.id })}
            />
          ))}
          <View style={{ flexDirection: 'row', gap: spacing[2], alignItems: 'flex-start' }}>
            <View accessibilityElementsHidden importantForAccessibility="no-hide-descendants" style={{ paddingTop: 2 }}>
              <SymbolView name={{ ios: 'lock.shield', android: 'verified_user', web: 'verified_user' } as SymbolViewProps['name']} size={18} tintColor={colors.mutedForeground} />
            </View>
            <Text variant="caption" style={{ flex: 1 }}>
              {t('mobile.fees.pay.secureNote')}
            </Text>
          </View>
        </>
      ) : null}
      {choice && description ? <PaySheet key={choice.payableId} choice={choice} description={description} invoice={invoice} onClose={() => setChoice(null)} /> : null}
    </Card>
  );
}

/**
 * The confirmation before leaving the app. Its `Idempotency-Key` stays while the same request is retried (`pay-key`) and the
 * server keeps one live attempt per invoice whatever the phone sends.
 */
function PaySheet({ choice, description, invoice, onClose }: { choice: Payable; description: string; invoice: Invoice; onClose: () => void }) {
  const t = useTranslations();
  const invoiceId = invoice.id;
  const onStarted = useCallback(
    (paymentId: string) => {
      onClose();
      router.push({ pathname: '/fees/payment/[paymentId]', params: { paymentId, invoiceId } });
    },
    [invoiceId, onClose],
  );
  const flow = usePayFlow(onStarted);
  const refreshFees = useRefreshFees();
  const reading = useIsFetching({ queryKey: invoiceKey(invoiceId), exact: true }) > 0;
  const working = flow.state.kind === 'working';
  const message = useFailureText(flow.state);
  useAnnounce(message);

  // While a payment is starting or the provider's page is open, nothing closes the sheet. What the API refused (nothing due,
  // already paid) may have changed the invoice: it is read again.
  const close = () => {
    if (working) return;
    if (flow.state.kind === 'failed') void refreshFees();
    onClose();
  };

  return (
    <Sheet visible title={t('family.fees.pay.confirmTitle')} onClose={close}>
      <Text>{description}</Text>
      <Notice tone="info">{t('mobile.fees.pay.leaveNotice')}</Notice>
      {message ? (
        <Notice tone="danger" accessibilityRole="alert" accessibilityLiveRegion="polite">
          {message}
        </Notice>
      ) : null}
      <Button
        label={working ? t('family.fees.pay.opening') : t('family.fees.pay.continue')}
        loading={working || reading}
        onPress={() => void flow.run(choice, { invoiceId, status: invoice.status, balanceMinor: invoice.balanceMinor })}
      />
      <Button variant="secondary" label={t('common.cancel')} disabled={working} onPress={close} />
    </Sheet>
  );
}

/** The sentence to show for a failed start (a hook, so that the translator is typed by the call, never passed around). */
function useFailureText(state: PayState): string | null {
  const t = useTranslations();
  if (state.kind === 'unsafe') return t('mobile.fees.pay.unsafeLink');
  if (state.kind !== 'failed') return null;
  const failure = startFailure(state.error);
  switch (failure.kind) {
    case 'starting':
      return t('mobile.fees.pay.stillStarting');
    case 'unknown':
      return t('mobile.fees.pay.startUnknown');
    case 'notAvailable':
      return [failure.detail ?? t('family.fees.pay.failed'), t('family.fees.pay.notAvailableHelp')].join(' ');
    case 'wait':
      return t('mobile.fees.pay.wait', { seconds: failure.seconds });
    case 'problem':
      return failure.detail;
    default:
      return t('family.fees.pay.failed');
  }
}
