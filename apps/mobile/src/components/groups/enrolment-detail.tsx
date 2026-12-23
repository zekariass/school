import { router } from 'expo-router';
import { useCallback, useState } from 'react';
import { ActivityIndicator, Alert, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { useAnnounce } from '@/lib/a11y/use-announce';
import { isUuid } from '@/lib/fees/model';
import { useEnrolment } from '@/lib/groups/queries';
import { runGroupPayment } from '@/lib/groups/pay-flow';
import {
  enrolmentTone,
  groupDisputeState,
  hasGroupReceipt,
  groupPayStepOf,
  groupRoomParams,
  isGone,
  knownEnrolmentStatus,
  knownGroupCancelCode,
  knownSectionStatus,
  knownSessionStatus,
  refundStateOf,
  sessionJoinState,
  sessionProgress,
  sessionTone,
} from '@/lib/groups/rules';
import type { GroupEnrolment, GroupSession } from '@/lib/groups/types';
import { LAST_MINUTE_MS, formatCountdown, holdRemainingMs, knownCancelledBy } from '@/lib/lessons/rules';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { useMoney } from '../fees/fee-ui';
import { useLessonPay } from '../lessons/use-lesson-pay';
import { useNow } from '../lessons/use-now';
import { ReportSheet } from '../moderation/report-sheet';
import { ReviewPanel } from '../reviews/review-panel';
import { ProblemBanner } from '../problem-banner';
import { Failure, NeedsConnection, NothingHere } from '../tutor-directory/states';
import { Button, Card, Text } from '../ui';

import { CancelEnrolmentSheet } from './cancel-sheet';
import { GroupDisputeSheet } from './dispute-sheet';
import { Pill, useGroupTimes } from './parts';

/**
 * One enrolment of the family: the class, its state, the pay step while a place is held, every class with its state, **Join** and
 * Watch from the session's own `canJoin`, Cancel with a fresh refund figure, who cancelled and why, the refund lines and Report. Every
 * control follows what the API sent (the enrolment's `capabilities`, each session's `canJoin`), never a role or the phone's clock
 * alone; the API decides again. A 404 is "nothing here".
 */
export function EnrolmentDetail({ enrolmentId }: { enrolmentId: string }) {
  const t = useTranslations();
  const { colors } = useAppTheme();
  const enrolment = useEnrolment(enrolmentId);
  const retry = () => void enrolment.refetch();
  if (enrolment.isError && isGone(enrolment.error)) return <NothingHere />;
  if (enrolment.isError && !enrolment.data) return <Failure error={enrolment.error} fallback={t('mobile.groups.enrolment.loadFailed')} onRetry={retry} />;
  if (!enrolment.data) return enrolment.fetchStatus === 'paused' ? <NeedsConnection onRetry={retry} /> : <ActivityIndicator color={colors.primary} />;
  return <Body enrolment={enrolment.data} />;
}

function Body({ enrolment }: { enrolment: GroupEnrolment }) {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const money = useMoney();
  const times = useGroupTimes();
  const [cancelling, setCancelling] = useState(false);
  const [reporting, setReporting] = useState(false);
  const status = knownEnrolmentStatus(enrolment.status);
  const paid = status === 'CONFIRMED' || status === 'COMPLETED';
  const now = useNow(paid, 30_000);
  const progress = sessionProgress(enrolment.sessions);
  const first = (enrolment.sessions ?? [])[0];
  const learner = enrolment.learner?.firstName ?? '';
  const tutorId = enrolment.tutor?.id;
  const cancelledBy = knownCancelledBy(enrolment.cancellation?.byRole);
  const refunds = (enrolment.refunds ?? []).flatMap((refund) => {
    const state = refundStateOf(refund.status);
    return state ? [{ id: refund.id, state, amountMinor: refund.amountMinor, currencyCode: refund.currencyCode }] : [];
  });

  return (
    <View style={{ gap: spacing[4] }}>
      <Card>
        <Pill label={t(status ? `mobile.groups.status.enrolment.${status}` : 'mobile.groups.status.unknown')} tone={enrolmentTone(status)} />
        <Text variant="heading">{enrolment.classTitle ?? ''}</Text>
        <Text>{t('mobile.groups.list.with', { name: enrolment.tutor?.displayName ?? t('mobile.lessons.confirm.tutorFallback') })}</Text>
        <Text variant="label">{learner ? t('mobile.groups.enrolment.for', { name: learner }) : t('mobile.groups.enrolment.forGone')}</Text>
        {first?.startsAt ? <Text variant="label">{`${times.weekday({ firstSessionAt: first.startsAt })}, ${times.clock(first.startsAt)}`}</Text> : null}
        {first?.startsAt ? <Text variant="caption">{times.yourZone(first.startsAt)}</Text> : null}
        {first?.startsAt ? <Text>{t('mobile.groups.enrolment.firstClass', { date: times.when(first.startsAt) })}</Text> : null}
        {enrolment.sectionStatus ? <Text variant="caption">{t(`mobile.groups.status.section.${knownSectionStatus(enrolment.sectionStatus)}`)}</Text> : null}
        {paid || progress.total > 0 ? <Text variant="caption">{t('mobile.groups.enrolment.progress', { done: progress.done, total: progress.total })}</Text> : null}
        {enrolment.amountMinor !== undefined && enrolment.currencyCode && paid ? <Text variant="label">{t('mobile.groups.enrolment.amount', { amount: money(enrolment.amountMinor, enrolment.currencyCode) })}</Text> : null}
      </Card>

      <PayStep enrolment={enrolment} />

      {paid ? <Text variant="caption">{t('mobile.groups.enrolment.booked')}</Text> : null}

      {(enrolment.sessions ?? []).length > 0 ? (
        <View style={{ gap: spacing[2] }} accessibilityLabel={t('mobile.groups.enrolment.sessions')}>
          <Text variant="heading">{t('mobile.groups.enrolment.sessions')}</Text>
          {(enrolment.sessions ?? []).map((session) => (
            <SessionRow key={session.id ?? session.seq} enrolmentId={enrolment.id} session={session} now={now} />
          ))}
          <Text variant="caption">{t('mobile.groups.enrolment.hostOnly')}</Text>
          <Text variant="caption">{t('mobile.groups.enrolment.notRecorded')}</Text>
        </View>
      ) : null}

      {enrolment.capabilities?.canCancel === true ? <Button variant="destructive" label={t('mobile.groups.cancel.button')} onPress={() => setCancelling(true)} /> : null}

      {status === 'CANCELLED' || status === 'REFUNDED' ? (
        <Card accessibilityRole="summary">
          <Text variant="heading">{t('mobile.groups.enrolment.cancelledTitle')}</Text>
          {status === 'REFUNDED' ? <Text>{t('mobile.groups.enrolment.refundedLate')}</Text> : null}
          {cancelledBy ? <Text>{t(`mobile.lessons.cancelledBy.${cancelledBy}`)}</Text> : null}
          {enrolment.cancellation?.reasonCode ? <Text variant="caption">{t(`mobile.lessons.reasons.${knownGroupCancelCode(enrolment.cancellation.reasonCode)}`)}</Text> : null}
          {enrolment.keptSessions ? <Text variant="caption">{t('mobile.groups.enrolment.kept', { count: enrolment.keptSessions })}</Text> : null}
        </Card>
      ) : null}

      {refunds.length > 0 ? (
        <Card accessibilityRole="summary">
          <Text variant="heading">{t('mobile.groups.enrolment.refundsTitle')}</Text>
          {refunds.map((refund) => (
            <Text key={refund.id ?? refund.state}>
              {t(`mobile.groups.enrolment.refund.${refund.state}`)}
              {refund.amountMinor !== undefined && refund.currencyCode ? ` ${money(refund.amountMinor, refund.currencyCode)}` : ''}
            </Text>
          ))}
        </Card>
      ) : null}

      {hasGroupReceipt(enrolment.status) && enrolment.id ? (
        <Button variant="secondary" label={t('mobile.groups.enrolment.receipt')} onPress={() => router.push({ pathname: '/tutor-directory/group-receipt/[enrolmentId]', params: { enrolmentId: enrolment.id! } })} />
      ) : null}
      {/* M50: absent while reviews are off in the country; otherwise "Rate this class" from the API's `review.canReview` and the family's own review. */}
      {enrolment.id ? <ReviewPanel source={{ kind: 'enrolment', id: enrolment.id }} state={enrolment.review} /> : null}

      {enrolment.classId ? <Button variant="secondary" label={t('mobile.groups.enrolment.viewClass')} onPress={() => router.push({ pathname: '/tutor-directory/group-class/[classId]', params: { classId: enrolment.classId! } })} /> : null}
      {tutorId && status !== 'HELD' && status !== 'EXPIRED' ? <Button variant="ghost" label={t('mobile.groups.enrolment.report')} onPress={() => setReporting(true)} /> : null}

      {cancelling && enrolment.id ? <CancelEnrolmentSheet enrolmentId={enrolment.id} onClose={() => setCancelling(false)} /> : null}
      {/* Until the API has a group target (M47b: TUTORING_GROUP_SESSION), the report is about the tutor's profile (the platform's reviewers). */}
      <ReportSheet target={reporting && tutorId ? { type: 'TUTOR_PROFILE', id: tutorId, schoolId: null } : null} onClose={() => setReporting(false)} />
    </View>
  );
}

/** One class: its number, day and time in the person's zone, its state, and Join / Watch while the API's `canJoin` says so. */
function SessionRow({ enrolmentId, session, now }: { enrolmentId: string | undefined; session: GroupSession; now: number }) {
  const t = useTranslations();
  const { colors, radiusRoles, spacing } = useAppTheme();
  const times = useGroupTimes();
  const [disputing, setDisputing] = useState(false);
  const state = sessionJoinState(session, now);
  const status = knownSessionStatus(session.status);
  // A class this enrolment no longer pays for (refunded or kept after a cancellation) says so.
  const notPaid = session.paid === false;
  const opensAt = session.joinOpensAt ? times.when(session.joinOpensAt) : '';
  const id = session.id;
  const dispute = groupDisputeState(session);
  return (
    <View style={{ gap: spacing[2], padding: spacing[3], borderRadius: radiusRoles.card, borderWidth: 1, borderColor: colors.border, backgroundColor: colors.card }}>
      <Text variant="label">{t('mobile.groups.enrolment.sessionNumber', { number: session.seq ?? 0 })}</Text>
      <Text>{times.when(session.startsAt)}</Text>
      <View style={{ flexDirection: 'row', flexWrap: 'wrap', gap: spacing[2] }}>
        <Pill label={t(`mobile.groups.status.session.${status}`)} tone={sessionTone(status)} />
        {notPaid ? <Pill label={t('mobile.groups.enrolment.notPaid')} tone="neutral" /> : null}
        {session.refunded === true && status === 'COMPLETED' ? <Pill label={t('mobile.groups.dispute.refundedPill')} tone="neutral" /> : null}
      </View>
      {dispute === 'open' ? <Text variant="caption">{t('mobile.groups.dispute.open')}</Text> : null}
      {dispute === 'refunded' ? <Text variant="caption">{t('mobile.groups.dispute.decidedRefunded')}</Text> : null}
      {dispute === 'completed' ? <Text variant="caption">{t('mobile.groups.dispute.decidedCompleted')}</Text> : null}
      {session.canDispute === true && id && enrolmentId ? <Button variant="secondary" label={t('mobile.groups.dispute.button')} onPress={() => setDisputing(true)} /> : null}
      {disputing && id && enrolmentId ? (
        <GroupDisputeSheet enrolmentId={enrolmentId} sessionId={id} until={session.disputeUntil ? times.when(session.disputeUntil) : ''} onClose={() => setDisputing(false)} />
      ) : null}
      {state === 'open' && id ? (
        <>
          <Button label={t('mobile.groups.enrolment.join')} onPress={() => router.push({ pathname: '/tutor-classroom/group/[sessionId]', params: groupRoomParams(id, 'family') })} />
          {/* The API sends no observer flag for a group session yet (M47b `canObserve`): Watch follows Join and a refusal is shown in the API's words. */}
          <Button variant="secondary" label={t('mobile.groups.enrolment.watch')} onPress={() => router.push({ pathname: '/tutor-classroom/group/[sessionId]', params: groupRoomParams(id, 'watch') })} />
        </>
      ) : state === 'later' ? (
        <Text variant="caption">{opensAt ? t('mobile.groups.enrolment.opensAt', { when: opensAt }) : t('mobile.groups.enrolment.opensSoon')}</Text>
      ) : null}
    </View>
  );
}

/**
 * The pay step of a held place. The countdown only informs: **the API says `canPay` and what became of the hold**, and the screen
 * reads the enrolment again while it is held (every five seconds once the countdown reached zero). A hold the API calls EXPIRED says
 * nothing was charged; a place whose payment started, or whose countdown ran out on this phone, is "we're checking your payment".
 * Pay hands over to the provider's page (the same hand-off as the fees); the device never says it was paid.
 */
function PayStep({ enrolment }: { enrolment: GroupEnrolment }) {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const money = useMoney();
  const held = enrolment.status === 'HELD';
  const now = useNow(held);
  const step = groupPayStepOf(enrolment, now);
  const remaining = holdRemainingMs(enrolment.holdExpiresAt, now);
  const lastMinute = step === 'pay' && remaining <= LAST_MINUTE_MS;
  useAnnounce(lastMinute ? t('mobile.groups.pay.lastMinute') : step === 'expired' ? t('mobile.groups.pay.expiredTitle') : step === 'checking' && held ? t('mobile.groups.pay.checkingBody') : null);

  const onStarted = useCallback(
    (paymentId: string) => {
      if (enrolment.id) router.push({ pathname: '/tutor-directory/group-payment/[paymentId]', params: { paymentId, enrolmentId: enrolment.id } });
    },
    [enrolment.id],
  );
  const pay = useLessonPay(onStarted, runGroupPayment);

  if (!held && enrolment.status !== 'EXPIRED') return null;
  if (step === 'expired') {
    // A payment started for this place: if money left the account it is returned, so the payment's status leads and "choose a time again"
    // is only the quiet way on (the enrolment is read again for a while: a late payment turns it into REFUNDED).
    const paymentId = isUuid(enrolment.paymentId) ? enrolment.paymentId : null;
    return (
      <Card accessibilityRole="alert">
        <Text variant="heading">{t('mobile.groups.pay.expiredTitle')}</Text>
        <Text>{t(paymentId ? 'mobile.groups.pay.expiredPaidBody' : 'mobile.groups.pay.expiredBody')}</Text>
        {paymentId && enrolment.id ? (
          <Button label={t('mobile.groups.pay.checkStarted')} onPress={() => router.push({ pathname: '/tutor-directory/group-payment/[paymentId]', params: { paymentId, enrolmentId: enrolment.id! } })} />
        ) : null}
        {enrolment.classId ? (
          <Button variant={paymentId ? 'ghost' : 'primary'} label={t('mobile.groups.pay.again')} onPress={() => router.replace({ pathname: '/tutor-directory/group-class/[classId]', params: { classId: enrolment.classId! } })} />
        ) : null}
      </Card>
    );
  }
  if (step === 'checking') {
    return (
      <Card accessibilityRole="alert">
        <Text variant="heading">{t('mobile.groups.pay.checkingTitle')}</Text>
        <Text>{t('mobile.groups.pay.checkingBody')}</Text>
        {isUuid(enrolment.paymentId) && enrolment.id ? (
          <Button
            variant="ghost"
            label={t('mobile.groups.pay.checkStarted')}
            onPress={() => router.push({ pathname: '/tutor-directory/group-payment/[paymentId]', params: { paymentId: enrolment.paymentId!, enrolmentId: enrolment.id! } })}
          />
        ) : null}
      </Card>
    );
  }
  if (step !== 'pay') return null;

  function confirmPay() {
    if (!enrolment.id) return;
    const id = enrolment.id;
    const amount = enrolment.amountMinor !== undefined && enrolment.currencyCode ? money(enrolment.amountMinor, enrolment.currencyCode) : '';
    Alert.alert(t('mobile.groups.pay.confirmTitle'), t('mobile.groups.pay.confirmBody', { amount }), [
      { text: t('common.cancel'), style: 'cancel' },
      { text: t('mobile.groups.pay.continue'), onPress: () => void pay.run(id) },
    ]);
  }

  return (
    <Card>
      <Text variant="heading">{t('mobile.groups.pay.title')}</Text>
      <Text>{t('mobile.groups.pay.lead')}</Text>
      <View accessibilityRole="timer" accessible accessibilityLabel={t('mobile.groups.pay.holdLabel', { time: formatCountdown(remaining) })}>
        <Text variant="title" tone={lastMinute ? 'destructive' : 'default'}>
          {formatCountdown(remaining)}
        </Text>
      </View>
      <Text variant="caption">{t('mobile.groups.pay.holdHint')}</Text>
      {pay.state.kind === 'failed' ? <ProblemBanner error={pay.state.error} fallbackTitle={t('mobile.groups.pay.failed')} fallbackBody={t('mobile.groups.pay.failedBody')} /> : null}
      {pay.state.kind === 'unsafe' ? <Text accessibilityRole="alert">{t('mobile.groups.pay.unsafe')}</Text> : null}
      <View style={{ gap: spacing[2] }}>
        <Button
          label={enrolment.amountMinor !== undefined && enrolment.currencyCode ? t('mobile.groups.pay.payAmount', { amount: money(enrolment.amountMinor, enrolment.currencyCode) }) : t('mobile.groups.pay.pay')}
          loading={pay.state.kind === 'working'}
          disabled={enrolment.capabilities?.canPay !== true}
          onPress={confirmPay}
        />
      </View>
    </Card>
  );
}
