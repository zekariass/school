import { router } from 'expo-router';
import { SymbolView, type SymbolViewProps } from 'expo-symbols';
import { useCallback, useState } from 'react';
import { View } from 'react-native';
import { useTranslations } from 'use-intl';

import { useAnnounce } from '@/lib/a11y/use-announce';
import type { Payable } from '@/lib/fees/checkout';
import { canOfferPay, invoiceTakesPayment, payableInstallments, startFailure } from '@/lib/fees/model';
import { pendingFor } from '@/lib/fees/pending';
import { usePendingPayment, useRefreshFees } from '@/lib/fees/queries';
import type { Invoice } from '@/lib/fees/types';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Button, Card, Sheet, Text } from '../ui';

import { useMoney } from './fee-ui';
import { usePayFlow, type PayState } from './use-pay-flow';

type Choice = Payable & { description: string };

/**
 * Paying an invoice in the app. "Pay securely" is offered only when the API says this guardian can pay (`canPay`) and the invoice
 * still asks for money; the amount is the invoice's, decided by the server, never sent from here. The payer confirms, the server
 * opens a checkout at the payment provider and the app opens the `https` address the API returned in the in-app browser. Nothing
 * on this card ever says a payment succeeded: that is the status screen's job, from what the server confirmed.
 */
export function PayCard({ invoice }: { invoice: Invoice }) {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const money = useMoney();
  const [choice, setChoice] = useState<Choice | null>(null);
  const pending = pendingFor(invoice.id, usePendingPayment());

  if (!invoiceTakesPayment(invoice.status) || invoice.balanceMinor <= 0) return null;
  if (!canOfferPay(invoice) && !pending) return null;
  const instalments = payableInstallments(invoice);
  const balance = money(invoice.balanceMinor, invoice.currencyCode);

  return (
    <Card>
      {pending ? (
        <View style={{ gap: spacing[2] }}>
          <Text>{t('family.fees.pay.started')}</Text>
          <Button
            variant="ghost"
            label={t('family.fees.pay.checkStarted')}
            onPress={() => router.push({ pathname: '/fees/payment/[paymentId]', params: { paymentId: pending.paymentId, invoiceId: invoice.id } })}
          />
        </View>
      ) : null}
      {canOfferPay(invoice) ? (
        <>
          <Text variant="heading">{t('family.fees.pay.stillToPay', { amount: balance })}</Text>
          <Button
            label={t('mobile.fees.pay.button', { amount: balance })}
            onPress={() =>
              setChoice({
                payableType: 'SCHOOL_INVOICE',
                payableId: invoice.id,
                description: t('family.fees.pay.confirmInvoice', { number: invoice.number, amount: balance }),
              })
            }
          />
          {instalments.map((instalment) => (
            <Button
              key={instalment.id}
              variant="ghost"
              label={t('family.fees.pay.instalmentButton', { number: instalment.number })}
              onPress={() =>
                setChoice({
                  payableType: 'SCHOOL_INVOICE_INSTALLMENT',
                  payableId: instalment.id,
                  description: t('family.fees.pay.confirmInstalment', { number: invoice.number, installment: instalment.number }),
                })
              }
            />
          ))}
          <View style={{ flexDirection: 'row', gap: spacing[2], alignItems: 'flex-start' }}>
            <View accessibilityElementsHidden importantForAccessibility="no-hide-descendants" style={{ paddingTop: 2 }}>
              <SymbolView name={{ ios: 'lock.shield', android: 'verified_user', web: 'verified_user' } as SymbolViewProps['name']} size={18} tintColor={colors.success} />
            </View>
            <Text variant="caption" style={{ flex: 1 }}>
              {t('mobile.fees.pay.secureNote')}
            </Text>
          </View>
        </>
      ) : null}
      {choice ? <PaySheet key={choice.payableId} choice={choice} invoiceId={invoice.id} onClose={() => setChoice(null)} /> : null}
    </Card>
  );
}

/**
 * The confirmation before leaving the app. Its `Idempotency-Key` stays while the same request is retried (see `usePayFlow`) and
 * the server keeps one live attempt per invoice whatever the phone sends.
 */
function PaySheet({ choice, invoiceId, onClose }: { choice: Choice; invoiceId: string; onClose: () => void }) {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const onStarted = useCallback(
    (paymentId: string) => {
      onClose();
      router.push({ pathname: '/fees/payment/[paymentId]', params: { paymentId, invoiceId } });
    },
    [invoiceId, onClose],
  );
  const flow = usePayFlow(invoiceId, onStarted);
  const refreshFees = useRefreshFees();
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
      <Text>{choice.description}</Text>
      <Text tone="muted">{t('mobile.fees.pay.leaveNotice')}</Text>
      {message ? (
        <View accessibilityRole="alert" accessibilityLiveRegion="polite" style={{ gap: spacing[2] }}>
          <Text tone="destructive">{message}</Text>
        </View>
      ) : null}
      <Button
        label={working ? t('family.fees.pay.opening') : t('family.fees.pay.continue')}
        loading={working}
        onPress={() => void flow.run({ payableType: choice.payableType, payableId: choice.payableId })}
      />
      <Button variant="ghost" label={t('common.cancel')} disabled={working} onPress={close} />
    </Sheet>
  );
}

/** The sentence to show for a failed start (a hook, so that the translator is typed by the call, never passed around). */
function useFailureText(state: PayState): string | null {
  const t = useTranslations();
  if (state.kind === 'unsafe') return t('family.fees.pay.unsafeLink');
  if (state.kind !== 'failed') return null;
  const failure = startFailure(state.error);
  switch (failure.kind) {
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
