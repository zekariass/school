import type { SemanticColors } from '@school/design-tokens';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { router } from 'expo-router';
import { SymbolView, type SymbolViewProps } from 'expo-symbols';
import { useCallback, useEffect, useRef } from 'react';
import { ActivityIndicator, AppState, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { useAnnounce } from '@/lib/a11y/use-announce';
import { ApiRequestError } from '@/lib/api-error';
import { lastAskedAt, noteAsked } from '@/lib/fees/asked';
import { isSettled, outcomeOf, shouldConfirmOnForeground, type Outcome } from '@/lib/fees/checkout';
import { confirmKey } from '@/lib/fees/keys';
import { isPaymentGone, needsConnection } from '@/lib/fees/model';
import { forgetPendingPayment } from '@/lib/fees/pending';
import { useRefreshFees, useStoredPayment } from '@/lib/fees/queries';
import { gk } from '@/lib/groups/keys';
import { paymentIsForEnrolment } from '@/lib/groups/rules';
import { bookingKey, bookingsRoot } from '@/lib/lessons/keys';
import { markPaid } from '@/lib/fees/receipt-watch';
import { confirmPayment } from '@/lib/fees/requests';
import type { PaymentStatusView } from '@/lib/fees/types';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { ProblemBanner } from '../problem-banner';
import { Button, Card, Text } from '../ui';

import { useMoney } from './fee-ui';

/** The words of the status screen: the school fees', the lesson's or the group class's (the same keys under each root). */
type ReturnWords = 'family.fees.paymentReturn' | 'mobile.lessons.return' | 'mobile.groups.return';

/** The tile of an outcome: success is green, waiting and review amber, a failure red, the rest neutral. */
const TONES: Record<Outcome, { soft: (c: SemanticColors) => string; ink: (c: SemanticColors) => string }> = {
  succeeded: { soft: (c) => c.successSoft, ink: (c) => c.success },
  pending: { soft: (c) => c.warningSoft, ink: (c) => c.warning },
  review: { soft: (c) => c.warningSoft, ink: (c) => c.warning },
  failed: { soft: (c) => c.dangerSoft, ink: (c) => c.destructive },
  cancelled: { soft: (c) => c.dangerSoft, ink: (c) => c.destructive },
  reversed: { soft: (c) => c.raised, ink: (c) => c.mutedForeground },
};

const ICONS: Record<Outcome, { ios: string; android: string }> = {
  succeeded: { ios: 'checkmark.circle.fill', android: 'check_circle' },
  pending: { ios: 'clock', android: 'schedule' },
  review: { ios: 'magnifyingglass', android: 'search' },
  failed: { ios: 'exclamationmark.circle', android: 'error' },
  cancelled: { ios: 'exclamationmark.circle', android: 'error' },
  reversed: { ios: 'arrow.uturn.backward.circle', android: 'undo' },
};

/**
 * What the server says about one payment, and nothing else. When the payer is back from the provider's page the app asks the server
 * to confirm (the server asks the provider; the provider's redirect is never read and never needed), once on arrival and again each
 * time the app comes back to the foreground while the payment is still open; the stored payment is read every few seconds while it is
 * open. "Payment confirmed" appears only for a stored status SUCCEEDED that needs no review; a status this screen does not know reads
 * as not confirmed. A dropped connection says "we will confirm and show it when it is paid" and never claims either result.
 */
export function PaymentStatus({ paymentId, invoiceId, lessonId, groupId }: { paymentId: string; invoiceId: string | null; lessonId?: string | null; groupId?: string | null }) {
  const t = useTranslations();
  const { colors, radiusRoles, spacing } = useAppTheme();
  const refreshFees = useRefreshFees();
  const client = useQueryClient();
  // A tutoring lesson's payment (M46) is read, confirmed and worded the same way; only its words and its way out differ.
  const lesson = lessonId ?? null;
  // A group-class place's payment (M47) is the same again, with the class's words and its enrolment as the way back.
  const group = groupId ?? null;
  const prefix: ReturnWords = group ? 'mobile.groups.return' : lesson ? 'mobile.lessons.return' : 'family.fees.paymentReturn';

  // The server asks the provider once on arrival, again on request and when the app returns to the foreground. When each payment
  // was last asked about is kept for the whole app (`asked.ts`), and a running ask is joined, never started a second time.
  const asked = useQuery({
    queryKey: confirmKey(paymentId),
    queryFn: () => {
      noteAsked(paymentId, Date.now());
      return confirmPayment(paymentId);
    },
    retry: false,
    staleTime: Infinity,
    gcTime: 0,
    refetchOnWindowFocus: false,
    refetchOnReconnect: false,
    networkMode: 'online',
  });
  const stored = useStoredPayment(paymentId, !asked.isPending);

  // Whichever answer is newer.
  const view: PaymentStatusView | undefined = asked.data && asked.dataUpdatedAt >= stored.dataUpdatedAt ? asked.data : (stored.data ?? asked.data);
  const outcome = view ? outcomeOf(view) : null;
  // The enrolment named in the route must be what this payment is for; otherwise the status is shown without the way back to the place.
  const otherPayable = group !== null && !!view && !paymentIsForEnrolment(view, group);
  const gone = isPaymentGone(asked.error) || isPaymentGone(stored.error);
  const offline = !view && (needsConnection(asked.error) || asked.fetchStatus === 'paused');

  // Coming back from the provider's page (a custom tab gives no "closed" signal on Android).
  const outcomeNow = useRef<Outcome | null>(null);
  useEffect(() => {
    outcomeNow.current = outcome;
  }, [outcome]);
  const refetchAsked = asked.refetch;
  const askAgain = useCallback(() => void refetchAsked({ cancelRefetch: false }), [refetchAsked]);
  useEffect(() => {
    const subscription = AppState.addEventListener('change', (next) => {
      if (next === 'active' && shouldConfirmOnForeground(outcomeNow.current, lastAskedAt(paymentId), Date.now())) askAgain();
    });
    return () => subscription.remove();
  }, [askAgain, paymentId]);

  useEffect(() => {
    // A settled payment is forgotten. One that is still open, or that a person has to check, stays reachable from its invoice.
    if (gone || (outcome !== null && isSettled(outcome))) forgetPendingPayment(paymentId);
    // The invoices and receipts change: read them again, and offer no "Pay" for this invoice until the ledger caught up.
    if (outcome === 'succeeded') {
      if (group && !otherPayable) {
        // The place is paid and confirmed on the server: read the enrolment and the lists again.
        void client.invalidateQueries({ queryKey: gk.enrolment(group) });
        void client.invalidateQueries({ queryKey: gk.enrolmentsRoot });
      } else if (lesson) {
        // The booking is paid and confirmed on the server: read the lesson and the lists again.
        void client.invalidateQueries({ queryKey: bookingKey(lesson) });
        void client.invalidateQueries({ queryKey: bookingsRoot });
      } else {
        markPaid(paymentId);
        void refreshFees();
      }
    }
  }, [client, gone, group, lesson, otherPayable, outcome, paymentId, refreshFees]);

  const announcement = outcome ? t(`${prefix}.${outcome}.title`) : gone ? t(`${prefix}.unknown.title`) : null;
  useAnnounce(announcement);

  const toInvoice = () =>
    group
      ? // The enrolment's page is usually already open under this screen: go back to it, never stack a second copy.
        router.dismissTo({ pathname: '/tutor-directory/group-enrolments/[enrolmentId]', params: { enrolmentId: group } })
      : lesson
      ? // The lesson's page is usually already open under this screen: go back to it, never stack a second copy.
        router.dismissTo({ pathname: '/tutor-directory/lesson/[bookingId]', params: { bookingId: lesson } })
      : invoiceId
        ? router.replace({ pathname: '/fees/invoice/[invoiceId]', params: { invoiceId } })
        : router.replace('/fees');
  const toReceipts = () => (group ? router.replace('/tutor-directory/group-enrolments') : lesson ? router.replace('/tutor-directory/lessons') : router.replace('/fees/receipts'));

  if (gone) return <Unknown lesson={lesson !== null} group={group !== null} />;
  if (!view || !outcome) {
    if (asked.isPending && !offline) {
      return (
        <View accessibilityRole="alert" accessibilityLiveRegion="polite" style={{ flexDirection: 'row', gap: spacing[3], alignItems: 'center', padding: spacing[4], borderRadius: radiusRoles.card, backgroundColor: colors.raised }}>
          <ActivityIndicator color={colors.primary} />
          <Text style={{ flex: 1 }}>{t(`${prefix}.checking`)}</Text>
        </View>
      );
    }
    return (
      <View style={{ gap: spacing[3] }}>
        {offline ? (
          <Card accessibilityRole="alert">
            <Text variant="heading">{t(`${prefix}.pending.title`)}</Text>
            <Text>{t('mobile.fees.status.offlineNote')}</Text>
          </Card>
        ) : (
          <ProblemBanner
            error={asked.error ?? stored.error}
            fallbackTitle={t('status.errorTitle')}
            fallbackBody={t(`${prefix}.loadFailed`)}
          />
        )}
        <Button label={t(`${prefix}.checkAgain`)} loading={asked.isFetching} onPress={askAgain} />
        <Links prefix={prefix} onInvoice={otherPayable ? undefined : toInvoice} onReceipts={toReceipts} />
      </View>
    );
  }

  return (
    <OutcomeCard
      prefix={prefix}
      view={view}
      outcome={outcome}
      error={asked.isError ? asked.error : null}
      checking={asked.isFetching}
      onCheck={askAgain}
      onInvoice={otherPayable ? undefined : toInvoice}
      onReceipts={toReceipts}
    />
  );
}

function OutcomeCard({
  prefix,
  view,
  outcome,
  error,
  checking,
  onCheck,
  onInvoice,
  onReceipts,
}: {
  prefix: ReturnWords;
  view: PaymentStatusView;
  outcome: Outcome;
  error: unknown;
  checking: boolean;
  onCheck: () => void;
  onInvoice: (() => void) | undefined;
  onReceipts: () => void;
}) {
  const t = useTranslations();
  const { colors, radiusRoles, spacing } = useAppTheme();
  const money = useMoney();
  const canCheck = outcome === 'pending' || outcome === 'failed' || outcome === 'cancelled';
  const dropped = error instanceof ApiRequestError && needsConnection(error);
  return (
    <View style={{ gap: spacing[4] }}>
      {error && !dropped ? <ProblemBanner error={error} fallbackTitle={t('status.errorTitle')} fallbackBody={t(`${prefix}.loadFailed`)} /> : null}
      <Card style={{ alignItems: 'center', paddingVertical: spacing[6] }}>
        <View
          accessibilityElementsHidden
          importantForAccessibility="no-hide-descendants"
          style={{ width: 56, height: 56, borderRadius: radiusRoles.control, backgroundColor: TONES[outcome].soft(colors), alignItems: 'center', justifyContent: 'center' }}>
          <SymbolView name={{ ...ICONS[outcome], web: ICONS[outcome].android } as SymbolViewProps['name']} size={28} tintColor={TONES[outcome].ink(colors)} />
        </View>
        <View accessibilityRole="alert" accessibilityLiveRegion="polite" style={{ gap: spacing[2], alignItems: 'center' }}>
          <Text variant="title2" style={{ textAlign: 'center' }}>
            {t(`${prefix}.${outcome}.title`)}
          </Text>
          <Text tone="muted" style={{ textAlign: 'center' }}>
            {t(`${prefix}.${outcome}.body`)}
          </Text>
        </View>
        {view.amountMinor === undefined ? null : (
          <Text>
            {t(`${prefix}.amountOfPayment`)} <Text variant="label">{money(view.amountMinor, view.currencyCode)}</Text>
          </Text>
        )}
        {dropped ? <Text tone="muted" style={{ textAlign: 'center' }}>{t('mobile.fees.status.offlineNote')}</Text> : null}
        </Card>
      {canCheck ? <Button variant="secondary" label={t(`${prefix}.checkAgain`)} loading={checking} onPress={onCheck} /> : null}
      <Links prefix={prefix} onInvoice={onInvoice} onReceipts={onReceipts} />
    </View>
  );
}

function Links({ prefix, onInvoice, onReceipts }: { prefix: ReturnWords; onInvoice: (() => void) | undefined; onReceipts: () => void }) {
  const t = useTranslations();
  return (
    <View style={{ gap: 12 }}>
      {onInvoice ? <Button label={t(`${prefix}.toInvoice`)} onPress={onInvoice} /> : null}
      <Button variant={onInvoice ? 'secondary' : 'primary'} label={t(`${prefix}.toReceipts`)} onPress={onReceipts} />
    </View>
  );
}

/** Another phone, a cleared session or another account: the screen does not guess. The invoices show what the server recorded. */
export function Unknown({ lesson = false, group = false }: { lesson?: boolean; group?: boolean }) {
  const t = useTranslations();
  const prefix: ReturnWords = group ? 'mobile.groups.return' : lesson ? 'mobile.lessons.return' : 'family.fees.paymentReturn';
  const { colors, radiusRoles, spacing } = useAppTheme();
  return (
    <View style={{ gap: spacing[4] }}>
      <Card style={{ alignItems: 'center', paddingVertical: spacing[6] }}>
        <View
          accessibilityElementsHidden
          importantForAccessibility="no-hide-descendants"
          style={{ width: 56, height: 56, borderRadius: radiusRoles.control, backgroundColor: colors.raised, alignItems: 'center', justifyContent: 'center' }}>
          <SymbolView name={{ ios: 'questionmark.circle', android: 'help', web: 'help' } as SymbolViewProps['name']} size={28} tintColor={colors.mutedForeground} />
        </View>
        <View accessibilityRole="alert" accessibilityLiveRegion="polite" style={{ gap: spacing[2], alignItems: 'center' }}>
          <Text variant="title2" style={{ textAlign: 'center' }}>
            {t(`${prefix}.unknown.title`)}
          </Text>
          <Text tone="muted" style={{ textAlign: 'center' }}>
            {t(`${prefix}.unknown.body`)}
          </Text>
        </View>
      </Card>
      <Button label={t(`${prefix}.toFees`)} onPress={() => router.replace(group ? '/tutor-directory/group-enrolments' : lesson ? '/tutor-directory/lessons' : '/fees')} />
      {lesson || group ? null : <Button variant="secondary" label={t(`${prefix}.toReceipts`)} onPress={() => router.replace('/fees/receipts')} />}
    </View>
  );
}
