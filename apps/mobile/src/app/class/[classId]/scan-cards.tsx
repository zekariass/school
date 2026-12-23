import { useNetworkState } from 'expo-network';
import { Stack, router, useLocalSearchParams } from 'expo-router';
import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { ActivityIndicator, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { useSlotLabel } from '@/components/attendance/date-switcher';
import { ChoiceChips } from '@/components/attendance-qr/choice-chips';
import { ResultBanner } from '@/components/attendance-qr/result-banner';
import { ScannerCamera } from '@/components/attendance-qr/lazy';
import { TONE_STYLE } from '@/components/attendance-qr/tone-style';
import { QueueIndicator } from '@/components/sync/queue-indicator';
import { ScreenBand } from '@/components/band';
import { Button, EmptyState, Screen, SectionLabel, Tag, Text } from '@/components/ui';
import { localDateIn } from '@/lib/attendance/dates';
import { isPeriodSlot } from '@/lib/attendance/period';
import { useClassSubjects } from '@/lib/attendance/use-class-lists';
import { useRoll } from '@/lib/attendance/use-roll';
import { useMe } from '@/lib/auth/use-me';
import { registerAttendanceQrWiper } from '@/lib/attendance-qr/memory';
import { canScanStudentCards } from '@/lib/attendance-qr/methods';
import { useQrMethods } from '@/lib/attendance-qr/queries';
import { CARD_DEDUPE_MS, SCAN_COOLDOWN_MS, ScanDeduper, classifyScan, systemNow } from '@/lib/attendance-qr/scan-input';
import { qrText, type Translate } from '@/lib/attendance-qr/text';
import { addQueued, applyEvent, tally, viewOf, viewOfEvent, type EntryView, type ScanEntry } from '@/lib/attendance-qr/scan-list';
import { useMyClass } from '@/lib/people/queries';
import { playFeedback } from '@/lib/points/feedback';
import { newOpId } from '@/lib/points/op-id';
import { requestFlush, syncEngine, useAttentionOperations, useSyncEvents } from '@/lib/sync/runtime';
import { isCheckinOp, isUuid } from '@/lib/sync/types';
import { useAppTheme } from '@/lib/theme/theme-provider';
import { useReduceMotion } from '@/lib/use-reduce-motion';

const LATE_MINUTES = [5, 10, 15, 30] as const;

/**
 * "Scan student cards": a continuous scanner for the printed cards (their static QR). Every read becomes one operation of
 * the sync outbox with its own `clientOpId` (`ATTENDANCE_CHECKIN`), sent at once when there is a connection and kept on the
 * phone (the card's token sealed, for at most a day) when there is none, so a scan applies exactly once whenever it gets
 * through. The answer (a first name and picture, when the API gives them; a short sentence otherwise) arrives through the
 * outbox's events, with a haptic and a sound for each result. The same card read again within a few seconds is one scan; the
 * server still decides everything else. A card that is not recognised, expired, revoked or from another school is shown
 * without any detail the API did not give. Nothing the camera sees is kept.
 */
export default function ScanCardsScreen() {
  const t = useTranslations();
  const { colors } = useAppTheme();
  const params = useLocalSearchParams<{ classId: string; slot?: string; subject?: string }>();
  const { classId } = params;
  const { cls, query: mine } = useMyClass(classId);
  const methods = useQrMethods(cls?.schoolId);
  const header = <Stack.Screen options={{ title: t('mobile.attendanceQr.scanner.title') }} />;

  if (!cls) {
    return (
      <Screen edges={['bottom']}>
        {header}
        {mine.isPending ? (
          <ActivityIndicator color={colors.primary} />
        ) : (
          <EmptyState icon={{ ios: 'questionmark.circle', android: 'help' }} title={t('mobile.classes.notFoundTitle')} body={t('mobile.classes.notFoundBody')}>
            <Button variant="secondary" label={t('common.back')} onPress={() => router.back()} />
          </EmptyState>
        )}
      </Screen>
    );
  }
  if (methods.known && !canScanStudentCards(methods)) {
    return (
      <Screen edges={['bottom']}>
        {header}
        <EmptyState icon={{ ios: 'qrcode.viewfinder', android: 'qr_code_scanner' }} title={t('mobile.attendanceQr.scanner.offTitle')} body={t('mobile.attendanceQr.scanner.offBody')}>
          <Button variant="secondary" label={t('common.back')} onPress={() => router.back()} />
        </EmptyState>
      </Screen>
    );
  }
  return <Scanner schoolId={cls.schoolId} classId={cls.id} initialSlot={params.slot ?? null} initialSubject={params.subject ?? null} />;
}

function Scanner({ schoolId, classId, initialSlot, initialSubject }: { schoolId: string; classId: string; initialSlot: string | null; initialSubject: string | null }) {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const slotLabel = useSlotLabel();
  const reduceMotion = useReduceMotion();
  const network = useNetworkState();
  const offline = network.isConnected === false;
  const me = useMe();
  const roll = useRoll({ schoolId, classId, date: null, slot: null });
  const subjects = useClassSubjects(schoolId, classId);
  const attention = useAttentionOperations().filter((op) => isCheckinOp(op) && op.classId === classId).length;

  const [slot, setSlot] = useState<string | null>(initialSlot && initialSlot.length <= 10 ? initialSlot : null);
  const [subjectId, setSubjectId] = useState<string | null>(initialSubject && isUuid(initialSubject) ? initialSubject : null);
  const [status, setStatus] = useState<'PRESENT' | 'LATE'>('PRESENT');
  const [minutesLate, setMinutesLate] = useState<number>(10);
  const [entries, setEntries] = useState<ScanEntry[]>([]);
  const [local, setLocal] = useState<EntryView | null>(null);
  const [paused, setPaused] = useState(false);
  const [deduper] = useState(() => new ScanDeduper(CARD_DEDUPE_MS, systemNow));
  const ownOps = useRef(new Set<string>());
  const cooldown = useRef<ReturnType<typeof setTimeout> | null>(null);

  // The recent scans name children: they live in this screen only and are dropped at sign-out.
  useEffect(() => {
    const wipe = () => {
      setEntries([]);
      setLocal(null);
      ownOps.current.clear();
      deduper.clear();
    };
    const unregister = registerAttendanceQrWiper(wipe);
    return () => {
      unregister();
      if (cooldown.current) clearTimeout(cooldown.current);
    };
  }, [deduper]);

  const slots = roll.roll?.slots ?? ['DAY'];
  const chosenSlot = slot ?? slots[0] ?? 'DAY';
  const period = isPeriodSlot(chosenSlot);
  const timeZone = roll.roll?.timeZone ?? me.data?.memberships.find((membership) => membership.schoolId === schoolId)?.timezone ?? null;
  const subjectList = subjects.data ?? [];

  // The result is shown, with its sound and haptic, when the outbox says what the server did.
  const onEvent = useCallback(
    (event: Parameters<typeof applyEvent>[1]) => {
      if (event.item.type !== 'ATTENDANCE_CHECKIN' || !ownOps.current.has(event.item.opId)) return;
      const view = viewOfEvent(event);
      if (view) playFeedback(TONE_STYLE[view.tone].feedback, reduceMotion);
      setEntries((previous) => applyEvent(previous, event));
      // What the teacher just saw is settled; a clash stays in the outbox for the teacher to decide.
      if (event.type === 'rejected' || event.type === 'expired') void syncEngine.dismiss(event.item.opId);
    },
    [reduceMotion],
  );
  useSyncEvents(onEvent);

  function showLocal(view: EntryView) {
    setLocal(view);
    playFeedback(TONE_STYLE[view.tone].feedback, reduceMotion);
    setPaused(true);
    if (cooldown.current) clearTimeout(cooldown.current);
    cooldown.current = setTimeout(() => setPaused(false), SCAN_COOLDOWN_MS);
  }

  async function onRead(data: string) {
    if (!timeZone) return;
    const scan = classifyScan(data);
    if (scan.kind === 'rotating') {
      if (deduper.accept('rotating')) showLocal({ tone: 'warning', key: 'scan.notACard', name: null, person: null, detail: null });
      return;
    }
    if (scan.kind === 'unknown') {
      if (deduper.accept('unknown')) showLocal({ tone: 'error', key: 'scan.unknown', name: null, person: null, detail: null });
      return;
    }
    // The same card within a few seconds is one scan (the server still decides everything else).
    if (!deduper.accept(scan.token)) return;

    const opId = newOpId();
    const now = Date.now();
    const me_ = me.data;
    if (!me_) return;
    const payloadStatus = status;
    const payloadMinutes = status === 'LATE' ? minutesLate : undefined;
    let outcome: Awaited<ReturnType<typeof syncEngine.enqueue>>;
    try {
      outcome = await syncEngine.enqueue(
        {
          type: 'ATTENDANCE_CHECKIN',
          opId,
          ownerId: me_.id,
          schoolId,
          classId,
          baseVersion: null,
          payload: {
            date: localDateIn(timeZone, now),
            slot: chosenSlot,
            ...(period && subjectId ? { subjectId } : {}),
            status: payloadStatus,
            ...(payloadMinutes !== undefined ? { minutesLate: payloadMinutes } : {}),
          },
        },
        { volatile: { token: scan.token } },
      );
    } catch {
      outcome = 'invalid';
    }
    if (outcome !== 'queued') {
      deduper.release(scan.token);
      showLocal({ tone: 'error', key: outcome === 'full' ? 'scan.full' : 'scan.notSaved', name: null, person: null, detail: null });
      return;
    }
    ownOps.current.add(opId);
    setEntries((previous) => addQueued(previous, { opId, scannedAt: now, status: payloadStatus, minutesLate: payloadMinutes ?? null }));
    setLocal(null);
    // "Got it": a light tap and the pick sound; the answer's own sound follows.
    playFeedback('pick', reduceMotion);
    requestFlush(0);
  }

  const latest = entries[0] ?? null;
  const latestView = local ?? (latest ? viewOf(latest, offline) : null);
  const totals = useMemo(() => tally(entries), [entries]);
  const frame = latestView ? TONE_STYLE[latestView.tone].accent(colors) : undefined;

  return (
    <Screen scroll edges={['bottom']} contentStyle={{ gap: spacing[4] }}>
      <Stack.Screen options={{ title: t('mobile.attendanceQr.scanner.title') }} />
      <ScreenBand title={t('mobile.attendanceQr.scanner.title')} />

      <View style={{ flexDirection: 'row', flexWrap: 'wrap', alignItems: 'center', gap: spacing[2] }}>
        {offline ? <Tag tone="danger" label={t('mobile.sync.offline')} /> : null}
        <QueueIndicator classId={classId} />
      </View>

      <ChoiceChips
        label={t('mobile.attendanceQr.scanner.mark')}
        options={[
          { value: 'PRESENT' as const, label: t('mobile.attendance.status.PRESENT') },
          { value: 'LATE' as const, label: t('mobile.attendance.status.LATE') },
        ]}
        value={status}
        onChange={setStatus}
      />
      {status === 'LATE' ? (
        <ChoiceChips label={t('mobile.attendanceQr.scanner.minutesLate')} options={LATE_MINUTES.map((value) => ({ value, label: t('mobile.attendanceQr.minutes', { minutes: value }) }))} value={minutesLate} onChange={setMinutesLate} />
      ) : null}
      {slots.length > 1 ? (
        <ChoiceChips label={t('mobile.attendance.slot.label')} options={slots.map((value) => ({ value, label: slotLabel(value) }))} value={chosenSlot} onChange={(value) => { setSlot(value); setSubjectId(null); }} />
      ) : null}
      {period && subjectList.length > 0 ? (
        <ChoiceChips
          label={t('mobile.attendance.period.subject')}
          options={[{ value: null as string | null, label: t('mobile.attendance.period.noSubject') }, ...subjectList.map((subject) => ({ value: subject.id as string | null, label: subject.name }))]}
          value={subjectId}
          onChange={setSubjectId}
        />
      ) : null}

      {timeZone ? (
        <ScannerCamera
          onRead={(data) => void onRead(data)}
          label={t('mobile.attendanceQr.scanner.cameraLabel')}
          explanation={t('mobile.attendanceQr.scanner.permissionBody')}
          frameColor={frame}
          paused={paused}
          hint={t('mobile.attendanceQr.scanner.hint')}
        />
      ) : (
        <ActivityIndicator color={colors.primary} />
      )}

      {latestView ? <ResultBanner tone={latestView.tone} message={describe(t, latestView)} detail={latestView.detail} person={latestView.person} /> : null}

      {attention > 0 ? (
        <Button variant="destructive" label={t('mobile.attendance.issues.banner', { count: attention })} onPress={() => router.push({ pathname: '/class/[classId]/attendance-issues', params: { classId } })} />
      ) : null}

      {entries.length > 0 ? (
        <View style={{ gap: spacing[2] }}>
          <SectionLabel label={t('mobile.attendanceQr.scanner.listTitle')} />
          <Text variant="callout" tone="muted">{t('mobile.attendanceQr.scanner.tally', { here: totals.here, late: totals.late, problems: totals.problems, waiting: totals.waiting })}</Text>
          {entries.map((entry) => {
            const view = viewOf(entry, offline);
            return <ResultBanner key={entry.opId} size="row" tone={view.tone} message={describe(t, view)} detail={view.detail} person={view.person} />;
          })}
        </View>
      ) : (
        <Text tone="muted">{t('mobile.attendanceQr.scanner.empty')}</Text>
      )}
    </Screen>
  );
}

/** The sentence of a result, with the first name when the API gave one. */
function describe(t: Translate, view: EntryView): string {
  return qrText(t, view.key, { name: view.name ?? '' });
}
