import { useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { ActivityIndicator, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { useFormatInstant } from '@/lib/calendar/use-format-instant';
import { hk } from '@/lib/home/keys';
import { useFamilyRequest } from '@/lib/home/queries';
import { acceptProposal, cancelFamilyRequest, declineProposal } from '@/lib/home/requests';
import { allSelected, chooseAgreed, closedLine, currentTimes, hasExpired, isGone, knownStatus, toggled } from '@/lib/home/rules';
import { FAMILY_REASONS, type FamilyRequest, type TimeOption } from '@/lib/home/types';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { useNow } from '../lessons/use-now';
import { Failure, NeedsConnection, NothingHere } from '../tutor-directory/states';
import { Button, Card, Text } from '../ui';

import { AddressForm } from './address-form';
import { AddressReveal } from './address-reveal';
import { HomeStatusChip, InlineProblem, PaymentNote, ReasonAction, TimeChoice, TimesList, useReasonText } from './parts';

/**
 * One home request of the family: the state, the learner's first name, the tutor, the family's words and the times; what each state
 * allows, as the API says it (`capabilities`): accept (all or some) or decline the tutor's proposal, cancel, and after an acceptance
 * the **address** (give it, and show it only when the person presses the button). The screen says plainly that payment is arranged
 * directly with the tutor: no price appears here. A request that waits for somebody is read again every minute. A 404 replaces the
 * whole screen with "nothing here": the request is not there for this person, and the screen never says why.
 */
export function FamilyRequestDetail({ requestId }: { requestId: string }) {
  const t = useTranslations();
  const { colors } = useAppTheme();
  const request = useFamilyRequest(requestId);
  const retry = () => void request.refetch();
  if (isGone(request.error)) return <NothingHere />;
  if (request.isError && !request.data) return <Failure error={request.error} fallback={t('mobile.home.detail.loadFailed')} onRetry={retry} />;
  if (!request.data) return request.fetchStatus === 'paused' ? <NeedsConnection onRetry={retry} /> : <ActivityIndicator color={colors.primary} />;
  return <RequestBody request={request.data} requestId={requestId} />;
}

function RequestBody({ request, requestId }: { request: FamilyRequest; requestId: string }) {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const format = useFormatInstant();
  const reasonText = useReasonText();
  const client = useQueryClient();
  const now = useNow(true, 15_000);
  const caps = request.capabilities;
  const status = knownStatus(request.status);
  const times = currentTimes(request);
  const expired = hasExpired(request.expiresAt, request.status, now);
  const learner = request.learner;

  const replace = async (answer?: FamilyRequest) => {
    if (answer) client.setQueryData(hk.familyOne(requestId), answer);
    await client.invalidateQueries({ queryKey: hk.family });
  };

  return (
    <View style={{ gap: spacing[4] }}>
      <Card>
        <HomeStatusChip status={status} />
        <Text variant="heading">{t('mobile.home.detail.title', { name: request.tutorName ?? '' })}</Text>
        {status === 'REQUESTED' ? <Text accessibilityRole="summary">{request.expiresAt && !expired ? t('mobile.home.detail.waiting', { until: format(request.expiresAt) }) : t('mobile.home.detail.waitingNoDate')}</Text> : null}
        {status === 'ACCEPTED' ? <Text accessibilityRole="summary">{t(request.addressGiven ? 'mobile.home.detail.acceptedAddressGiven' : 'mobile.home.detail.accepted')}</Text> : null}
        <Text variant="label">{t('mobile.home.detail.learner')}</Text>
        <Text>{learner?.available === false || !learner?.firstName ? t('mobile.home.detail.learnerUnavailable') : learner.firstName}</Text>
        {request.requirements ? (
          <>
            <Text variant="label">{t('mobile.home.detail.requirements')}</Text>
            <Text>{request.requirements}</Text>
          </>
        ) : null}
        <TimesList times={times.times} label={t(`mobile.home.detail.timesKind.${times.kind}`)} />
        {times.kind === 'proposed' && (request.preferredTimes?.length ?? 0) > 0 ? <TimesList times={request.preferredTimes ?? []} label={t('mobile.home.detail.timesKind.yourPreferred')} /> : null}
      </Card>

      {status === 'PROPOSED' ? <Proposal request={request} requestId={requestId} expired={expired} replace={replace} /> : null}

      {status === 'ACCEPTED' && caps?.canGiveAddress ? <AddressForm requestId={requestId} given={request.addressGiven === true} /> : null}
      {status === 'ACCEPTED' && caps?.canReadAddress && request.addressGiven ? (
        <>
          <AddressReveal requestId={requestId} role="family" />
          {request.readableUntil ? <Text variant="caption">{t('mobile.home.detail.readableUntil', { until: format(request.readableUntil) })}</Text> : null}
        </>
      ) : null}

      {status === 'DECLINED' || status === 'CANCELLED' ? (
        <Card accessibilityRole="summary">
          <Text variant="heading">{t('mobile.home.closed.title')}</Text>
          <Text>{t(`mobile.home.closed.${closedLine(request, 'family')}`)}</Text>
          {request.reasonCode ? <Text variant="caption">{reasonText(request.reasonCode)}</Text> : null}
        </Card>
      ) : null}
      {status === 'COMPLETED' ? <Text tone="muted" accessibilityRole="summary">{t('mobile.home.detail.completedBody')}</Text> : null}

      <PaymentNote />

      {(status === 'REQUESTED' || status === 'ACCEPTED') && caps?.canCancel ? (
        <ReasonAction
          label={t('mobile.home.detail.cancel')}
          title={t('mobile.home.detail.cancelTitle')}
          description={t(status === 'ACCEPTED' ? 'mobile.home.detail.cancelBodyAccepted' : 'mobile.home.detail.cancelBody')}
          confirmLabel={t('mobile.home.detail.cancelConfirm')}
          codes={FAMILY_REASONS}
          run={(code) => cancelFamilyRequest(requestId, code)}
          onDone={() => void replace()}
        />
      ) : null}
    </View>
  );
}

/** The tutor proposed other times: choose which of them suit, or decline. The API checks again (a time that passed or clashes is refused). */
function Proposal({ request, requestId, expired, replace }: { request: FamilyRequest; requestId: string; expired: boolean; replace: (answer?: FamilyRequest) => Promise<void> }) {
  const t = useTranslations();
  const proposed = request.proposedTimes ?? [];
  const [selected, setSelected] = useState<ReadonlySet<string>>(() => allSelected(proposed));
  const [pending, setPending] = useState(false);
  const [error, setError] = useState<unknown>(null);
  const caps = request.capabilities;
  const agreement = chooseAgreed(proposed, selected);

  const accept = async (times: readonly TimeOption[] | undefined) => {
    setPending(true);
    setError(null);
    try {
      await replace(await acceptProposal(requestId, times));
    } catch (failure) {
      setError(failure);
    } finally {
      setPending(false);
    }
  };

  return (
    <Card>
      <Text variant="heading">{t('mobile.home.proposal.title')}</Text>
      <Text>{expired ? t('mobile.home.proposal.expired') : t('mobile.home.proposal.body')}</Text>
      {caps?.canAcceptProposal ? <TimeChoice legend={t('mobile.home.proposal.choose')} times={proposed} selected={selected} onToggle={(key) => setSelected((current) => toggled(current, key))} /> : null}
      {error ? <InlineProblem error={error} fallback={t('mobile.home.proposal.acceptFailed')} /> : null}
      {caps?.canAcceptProposal ? <Button label={pending ? t('mobile.home.proposal.accepting') : t('mobile.home.proposal.accept')} disabled={!agreement.ok || pending} loading={pending} onPress={() => agreement.ok && void accept(agreement.times)} /> : null}
      {caps?.canDecline ? (
        <ReasonAction
          label={t('mobile.home.proposal.decline')}
          title={t('mobile.home.proposal.declineTitle')}
          description={t('mobile.home.proposal.declineBody')}
          confirmLabel={t('mobile.home.proposal.declineConfirm')}
          codes={FAMILY_REASONS}
          run={(code) => declineProposal(requestId, code)}
          onDone={() => void replace()}
        />
      ) : null}
      {caps?.canCancel && !caps.canDecline ? (
        <ReasonAction
          label={t('mobile.home.proposal.cancel')}
          title={t('mobile.home.proposal.cancelTitle')}
          confirmLabel={t('mobile.home.proposal.cancelConfirm')}
          codes={FAMILY_REASONS}
          run={(code) => cancelFamilyRequest(requestId, code)}
          onDone={() => void replace()}
        />
      ) : null}
    </Card>
  );
}
