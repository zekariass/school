import { useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { ActivityIndicator, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { useFormatInstant } from '@/lib/calendar/use-format-instant';
import { hk } from '@/lib/home/keys';
import { useTutorRequest } from '@/lib/home/queries';
import { acceptRequest, cancelTutorRequest, completeRequest, declineRequest, proposeTimes } from '@/lib/home/requests';
import { allSelected, areaNameOf, buildProposal, chooseAgreed, closedLine, currentTimes, dayRange, defaultLength, hasExpired, isGone, knownStatus, lengthsFor, startRow, timeProblems, toggled, withOfferedLength, type TimeRow } from '@/lib/home/rules';
import { TUTOR_CANCEL_REASONS, TUTOR_DECLINE_REASONS, type TimeOption, type TutorRequest } from '@/lib/home/types';
import { usePreferences } from '@/lib/preferences/preferences-provider';
import { localName } from '@/lib/tutor-directory/model';
import { useOwnServices } from '@/lib/tutoring/queries';
import { dayIn, zoneNote } from '@/lib/tutoring/week';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { useViewerZone } from '../lessons/parts';
import { useNow } from '../lessons/use-now';
import { Failure, NeedsConnection, NothingHere } from '../tutor-directory/states';
import { Button, Card, Sheet, Text } from '../ui';

import { AddressReveal } from './address-reveal';
import { HomeStatusChip, InlineProblem, PaymentNote, ReasonAction, TimeChoice, TimesList, useAgeBandText, useReasonText } from './parts';
import { TimeRowsField } from './time-rows-field';

/**
 * One home request as the tutor sees it: the learner's first name, age band and grade, the family's area, the requirements text and
 * the times, never who the family is. What the tutor may do is the API's `capabilities`: accept (all the times or the ones that
 * suit), decline with a reason, propose other times (once), mark it completed once the lesson took place, cancel, and, once accepted
 * and the family has given it, show the address (and the requesting adult's given name, which appears only there). No price:
 * payment is arranged directly with the family. A 404 replaces the whole screen with "nothing here".
 */
export function TutorRequestDetail({ requestId }: { requestId: string }) {
  const t = useTranslations();
  const { colors } = useAppTheme();
  const request = useTutorRequest(requestId);
  const retry = () => void request.refetch();
  if (isGone(request.error)) return <NothingHere />;
  if (request.isError && !request.data) return <Failure error={request.error} fallback={t('mobile.home.tutor.loadFailed')} onRetry={retry} />;
  if (!request.data) return request.fetchStatus === 'paused' ? <NeedsConnection onRetry={retry} /> : <ActivityIndicator color={colors.primary} />;
  return <Body request={request.data} requestId={requestId} />;
}

function Body({ request, requestId }: { request: TutorRequest; requestId: string }) {
  const t = useTranslations();
  const { locale } = usePreferences();
  const { spacing } = useAppTheme();
  const format = useFormatInstant();
  const ageText = useAgeBandText();
  const reasonText = useReasonText();
  const client = useQueryClient();
  const now = useNow(true, 15_000);
  const caps = request.capabilities;
  const status = knownStatus(request.status);
  const times = currentTimes(request);
  const expired = hasExpired(request.expiresAt, request.status, now);
  const learner = request.learner;
  const services = useOwnServices();
  // The area is named from the tutor's own places when it is one of them; an area inside one is "inside one of your places".
  const homeService = (services.data?.services ?? []).find((service) => service.deliveryMode === 'HOME');
  const areaName = areaNameOf(request.areaId, homeService?.locations, (name) => localName(name, locale));
  const [selected, setSelected] = useState<ReadonlySet<string>>(() => allSelected(request.preferredTimes ?? []));
  const [proposing, setProposing] = useState(false);
  const [completing, setCompleting] = useState(false);
  const [pending, setPending] = useState(false);
  const [error, setError] = useState<unknown>(null);
  const agreement = chooseAgreed(request.preferredTimes ?? [], selected);

  const replace = async (answer?: TutorRequest) => {
    if (answer) client.setQueryData(hk.tutorOne(requestId), answer);
    await client.invalidateQueries({ queryKey: hk.tutor });
  };
  const accept = async (agreed: readonly TimeOption[] | undefined) => {
    setPending(true);
    setError(null);
    try {
      await replace(await acceptRequest(requestId, agreed));
    } catch (failure) {
      setError(failure);
    } finally {
      setPending(false);
    }
  };

  return (
    <View style={{ gap: spacing[4] }}>
      <Card>
        <HomeStatusChip status={status} />
        <Text variant="heading">{t('mobile.home.tutor.title')}</Text>
        {status === 'REQUESTED' && request.expiresAt ? <Text accessibilityRole="summary">{expired ? t('mobile.home.tutor.expired') : t('mobile.home.tutor.answerBy', { until: format(request.expiresAt) })}</Text> : null}
        <Text variant="label">{t('mobile.home.tutor.learner')}</Text>
        {learner ? (
          <Text>
            {[learner.firstName, learner.ageBand ? ageText(learner.ageBand) : '', learner.gradeLabel ?? localName(learner.grade, locale)].filter(Boolean).join(' · ')}
          </Text>
        ) : (
          <Text tone="muted">{t('mobile.home.tutor.learnerWithheld')}</Text>
        )}
        <Text variant="label">{t('mobile.home.tutor.area')}</Text>
        <Text>{areaName || t('mobile.home.tutor.areaInside')}</Text>
        {request.requirements ? (
          <>
            <Text variant="label">{t('mobile.home.tutor.requirements')}</Text>
            <Text>{request.requirements}</Text>
          </>
        ) : null}
        <TimesList times={times.times} label={t(`mobile.home.detail.timesKind.${times.kind}`)} />
      </Card>

      {caps?.canAccept ? (
        <Card>
          <Text variant="heading">{t('mobile.home.tutor.acceptTitle')}</Text>
          <Text>{t('mobile.home.tutor.acceptBody')}</Text>
          <TimeChoice legend={t('mobile.home.tutor.acceptChoose')} times={request.preferredTimes ?? []} selected={selected} onToggle={(key) => setSelected((current) => toggled(current, key))} />
          {error ? <InlineProblem error={error} fallback={t('mobile.home.tutor.acceptFailed')} /> : null}
          <Button label={pending ? t('mobile.home.tutor.accepting') : t('mobile.home.tutor.accept')} disabled={!agreement.ok || pending} loading={pending} onPress={() => agreement.ok && void accept(agreement.times)} />
        </Card>
      ) : null}

      {caps?.canPropose ? <Button variant="ghost" label={t('mobile.home.tutor.propose')} onPress={() => setProposing(true)} /> : null}
      {caps?.canDecline ? (
        <ReasonAction
          label={t('mobile.home.tutor.decline')}
          title={t('mobile.home.tutor.declineTitle')}
          description={t('mobile.home.tutor.declineBody')}
          confirmLabel={t('mobile.home.tutor.declineConfirm')}
          codes={TUTOR_DECLINE_REASONS}
          run={(code) => declineRequest(requestId, code)}
          onDone={() => void replace()}
        />
      ) : null}
      {caps?.canComplete ? <Button label={t('mobile.home.tutor.complete')} onPress={() => setCompleting(true)} /> : null}
      {caps?.canCancel ? (
        <ReasonAction
          label={t('mobile.home.tutor.cancel')}
          title={t('mobile.home.tutor.cancelTitle')}
          description={t('mobile.home.tutor.cancelBody')}
          confirmLabel={t('mobile.home.tutor.cancelConfirm')}
          codes={TUTOR_CANCEL_REASONS}
          run={(code) => cancelTutorRequest(requestId, code)}
          onDone={() => void replace()}
        />
      ) : null}

      {status === 'PROPOSED' ? <Text tone="muted" accessibilityRole="summary">{t('mobile.home.tutor.proposedWaiting')}</Text> : null}

      {status === 'ACCEPTED' && caps?.canReadAddress && request.addressShared ? <AddressReveal requestId={requestId} role="tutor" /> : null}
      {status === 'ACCEPTED' && !request.addressShared ? <Text tone="muted" accessibilityRole="summary">{t('mobile.home.tutor.addressNotYet')}</Text> : null}
      {status === 'ACCEPTED' && request.readableUntil ? <Text variant="caption">{t('mobile.home.tutor.readableUntil', { until: format(request.readableUntil) })}</Text> : null}

      {status === 'DECLINED' || status === 'CANCELLED' ? (
        <Card accessibilityRole="summary">
          <Text variant="heading">{t('mobile.home.closed.title')}</Text>
          <Text>{t(`mobile.home.closed.${closedLine(request, 'tutor')}`)}</Text>
          {request.reasonCode ? <Text variant="caption">{reasonText(request.reasonCode)}</Text> : null}
        </Card>
      ) : null}
      {status === 'COMPLETED' ? <Text tone="muted" accessibilityRole="summary">{t('mobile.home.tutor.completedBody')}</Text> : null}

      <PaymentNote />

      {proposing ? <ProposeSheet request={request} requestId={requestId} onClose={() => setProposing(false)} onDone={replace} /> : null}
      {completing ? <CompleteSheet requestId={requestId} onClose={() => setCompleting(false)} onDone={replace} /> : null}
    </View>
  );
}

/** "Mark as completed": a confirmation, with the API's own words when the last lesson has not taken place yet (409 `tutoring.home_not_finished`). */
function CompleteSheet({ requestId, onClose, onDone }: { requestId: string; onClose: () => void; onDone: (answer?: TutorRequest) => Promise<void> }) {
  const t = useTranslations();
  const [pending, setPending] = useState(false);
  const [error, setError] = useState<unknown>(null);
  const confirm = async () => {
    setPending(true);
    setError(null);
    try {
      await onDone(await completeRequest(requestId));
      onClose();
    } catch (failure) {
      setError(failure);
      setPending(false);
    }
  };
  return (
    <Sheet visible title={t('mobile.home.tutor.completeTitle')} onClose={onClose}>
      <Text>{t('mobile.home.tutor.completeBody')}</Text>
      {error ? <InlineProblem error={error} fallback={t('mobile.home.tutor.completeFailed')} /> : null}
      <Button label={t('mobile.home.tutor.completeConfirm')} loading={pending} disabled={pending} onPress={() => void confirm()} />
      <Button variant="ghost" label={t('common.cancel')} onPress={onClose} />
    </Sheet>
  );
}

/** Propose other times (one to five, on the tutor's own wall clock in their zone, with the zone named). Sent once; the API checks notice, horizon and lengths. */
function ProposeSheet({ request, requestId, onClose, onDone }: { request: TutorRequest; requestId: string; onClose: () => void; onDone: (answer?: TutorRequest) => Promise<void> }) {
  const t = useTranslations();
  const zone = useViewerZone();
  const services = useOwnServices();
  // Lengths the API accepts: the tutor's own home service's, else the platform's list, else those of the request being answered
  // (never a guess such as an hour that may not be offered).
  const homeService = (services.data?.services ?? []).find((service) => service.deliveryMode === 'HOME' && service.status !== 'PAUSED');
  const lengths = lengthsFor(
    (homeService?.prices ?? []).map((price) => price.durationMinutes),
    services.data?.durations,
    [...(request.preferredTimes ?? []), ...(request.proposedTimes ?? [])].map((time) => time.durationMinutes),
  );
  const [now] = useState(() => Date.now());
  const range = dayRange(dayIn(now, zone), undefined, homeService?.bookingHorizonDays);
  const [picked, setRows] = useState<TimeRow[]>(() => [startRow(range.first, defaultLength(lengths))]);
  // A length that is not (or no longer) offered, because the lengths arrived after the row was made, becomes the default one.
  const rows = picked.map((row) => withOfferedLength(row, lengths));
  const [shown, setShown] = useState<ReturnType<typeof timeProblems> | null>(null);
  const [pending, setPending] = useState(false);
  const [error, setError] = useState<unknown>(null);

  const submit = async () => {
    // The clock is read again at the moment of sending.
    const sending = { zone, now: Date.now() };
    const times = buildProposal(rows, sending);
    if (!times) {
      setShown(timeProblems(rows, sending));
      return;
    }
    setShown(null);
    setPending(true);
    setError(null);
    try {
      await onDone(await proposeTimes(requestId, times));
      onClose();
    } catch (failure) {
      setError(failure);
      setPending(false);
    }
  };

  return (
    <Sheet visible title={t('mobile.home.propose.title')} onClose={onClose}>
      <Text>{t('mobile.home.propose.description')}</Text>
      <TimeRowsField
        legend={t('mobile.home.propose.times')}
        hint={t('mobile.home.propose.hint')}
        rows={rows}
        onChange={setRows}
        lengths={lengths}
        zoneNote={t('mobile.home.times.yourZone', { zone: zoneNote(zone, now) })}
        firstDay={range.first}
        lastDay={range.last}
        problems={shown?.rows}
        noTimes={shown?.noTimes}
      />
      {error ? <InlineProblem error={error} fallback={t('mobile.home.propose.failed')} /> : null}
      <Button label={t('mobile.home.propose.submit')} loading={pending} disabled={pending} onPress={() => void submit()} />
      <Button variant="ghost" label={t('common.cancel')} onPress={onClose} />
    </Sheet>
  );
}
