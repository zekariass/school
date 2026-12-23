import { useQueryClient } from '@tanstack/react-query';
import { Stack, router, useLocalSearchParams } from 'expo-router';
import { useRef, useState } from 'react';
import { ActivityIndicator, Alert, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { useSlotLabel } from '@/components/attendance/date-switcher';
import { ChoiceChips } from '@/components/attendance-qr/choice-chips';
import { CodeDisplay } from '@/components/attendance-qr/lazy';
import { LiveList } from '@/components/attendance-qr/live-list';
import { ProblemBanner } from '@/components/problem-banner';
import { ScreenBand } from '@/components/band';
import { Button, Card, EmptyState, Notice, Screen, Text } from '@/components/ui';
import { ApiRequestError, problemOf } from '@/lib/api-error';
import { isPeriodSlot } from '@/lib/attendance/period';
import { useClassSubjects } from '@/lib/attendance/use-class-lists';
import { useRoll } from '@/lib/attendance/use-roll';
import { sessionKey } from '@/lib/attendance-qr/keys';
import { canShowClassCode } from '@/lib/attendance-qr/methods';
import { useQrMethods } from '@/lib/attendance-qr/queries';
import { closeSession, openClassSession } from '@/lib/attendance-qr/requests';
import {
  CLASS_DURATIONS,
  DEFAULT_CLASS_DURATION,
  LATE_AFTER_CHOICES,
  openClassRequest,
  openFailure,
  type QrSessionView,
} from '@/lib/attendance-qr/session-model';
import { formatClock } from '@/lib/attendance-qr/time';
import { useMyClass } from '@/lib/people/queries';
import { newOpId } from '@/lib/points/op-id';
import { usePreferences } from '@/lib/preferences/preferences-provider';
import { isUuid } from '@/lib/sync/types';
import { useAppTheme } from '@/lib/theme/theme-provider';

/**
 * "Show class code": the teacher opens a rotating code for today's roll (a slot, a subject for a period, how long it lives,
 * when a check-in counts as late) and holds the phone up. Students scan it with their own phones; the live list below shows
 * who checked in, with LATE badges, and an entry can be taken off the roll. The codes are kept in this screen's memory only
 * (see `CodeDisplay`); closing the session stops them at once.
 */
export default function ClassCodeScreen() {
  const t = useTranslations();
  const { spacing, colors } = useAppTheme();
  const params = useLocalSearchParams<{ classId: string; slot?: string; subject?: string }>();
  const { classId } = params;
  const { cls, query: mine } = useMyClass(classId);
  const schoolId = cls?.schoolId;
  const methods = useQrMethods(schoolId);
  const [session, setSession] = useState<QrSessionView | null>(null);

  const header = <Stack.Screen options={{ title: t('mobile.attendanceQr.classCode.title'), gestureEnabled: true }} />;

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

  if (methods.known && !canShowClassCode(methods)) {
    return (
      <Screen edges={['bottom']}>
        {header}
        <EmptyState icon={{ ios: 'qrcode', android: 'qr_code_2' }} title={t('mobile.attendanceQr.classCode.offTitle')} body={t('mobile.attendanceQr.classCode.offBody')}>
          <Button variant="secondary" label={t('common.back')} onPress={() => router.back()} />
        </EmptyState>
      </Screen>
    );
  }

  return (
    <Screen scroll edges={['bottom']} contentStyle={{ gap: spacing[5] }}>
      {header}
      <ScreenBand title={t('mobile.attendanceQr.classCode.title')} />
      {session && schoolId ? (
        <Shown schoolId={schoolId} className={cls.name} session={session} onClosed={() => router.back()} />
      ) : (
        <Setup schoolId={schoolId!} classId={cls.id} initialSlot={params.slot ?? null} initialSubject={params.subject ?? null} onOpened={setSession} />
      )}
    </Screen>
  );
}

function Setup({ schoolId, classId, initialSlot, initialSubject, onOpened }: { schoolId: string; classId: string; initialSlot: string | null; initialSubject: string | null; onOpened: (session: QrSessionView) => void }) {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const slotLabel = useSlotLabel();
  const queryClient = useQueryClient();
  const roll = useRoll({ schoolId, classId, date: null, slot: null });
  const subjects = useClassSubjects(schoolId, classId);
  const slots = roll.roll?.slots ?? (initialSlot ? [initialSlot] : ['DAY']);
  const [slot, setSlot] = useState<string | null>(initialSlot && initialSlot.length <= 10 ? initialSlot : null);
  const [subjectId, setSubjectId] = useState<string | null>(initialSubject && isUuid(initialSubject) ? initialSubject : null);
  const [duration, setDuration] = useState<number>(DEFAULT_CLASS_DURATION);
  const [lateAfter, setLateAfter] = useState<number>(0);
  const [opening, setOpening] = useState(false);
  const [error, setError] = useState<unknown>(null);
  // One key per tap, reused for a retry of the same choice (a lost answer finds the session the first call opened).
  const attempt = useRef<{ key: string; choice: string } | null>(null);

  const chosenSlot = slot ?? slots[0] ?? 'DAY';
  const period = isPeriodSlot(chosenSlot);
  const subjectList = subjects.data ?? [];

  async function open() {
    const body = openClassRequest({ slot: chosenSlot, subjectId: period ? subjectId : null, durationMinutes: duration, lateAfterMinutes: lateAfter });
    const choice = JSON.stringify(body);
    if (attempt.current?.choice !== choice) attempt.current = { key: newOpId(), choice };
    setOpening(true);
    setError(null);
    try {
      const opened = await openClassSession(schoolId, classId, body, attempt.current.key);
      attempt.current = null;
      queryClient.removeQueries({ queryKey: sessionKey(schoolId, opened.id) });
      onOpened(opened);
    } catch (failure) {
      setError(failure);
    } finally {
      setOpening(false);
    }
  }

  const failure = error ? openFailure(error instanceof ApiRequestError ? error.status : undefined, problemOf(error)?.code) : null;
  const failureKey = failure === 'locked' ? 'locked' : failure === 'methodOff' ? 'methodOff' : failure === 'schoolNotActive' ? 'schoolNotActive' : failure === 'forbidden' ? 'forbidden' : null;

  return (
    <View style={{ gap: spacing[4] }}>
      <Card>
        <Text variant="heading">{t('mobile.attendanceQr.classCode.setupTitle')}</Text>
        <Text variant="callout" tone="muted">
          {t('mobile.attendanceQr.classCode.setupBody')}
        </Text>
      </Card>

      {slots.length > 1 ? (
        <ChoiceChips label={t('mobile.attendance.slot.label')} options={slots.map((value) => ({ value, label: slotLabel(value) }))} value={chosenSlot} onChange={(value) => { setSlot(value); setSubjectId(null); }} />
      ) : null}
      {period && subjectList.length > 0 ? (
        <ChoiceChips
          label={t('mobile.attendance.period.subject')}
          hint={t('mobile.attendance.period.subjectHint')}
          options={[{ value: null as string | null, label: t('mobile.attendance.period.noSubject') }, ...subjectList.map((subject) => ({ value: subject.id as string | null, label: subject.name }))]}
          value={subjectId}
          onChange={setSubjectId}
        />
      ) : null}
      <ChoiceChips
        label={t('mobile.attendanceQr.classCode.duration')}
        hint={t('mobile.attendanceQr.classCode.durationHint')}
        options={CLASS_DURATIONS.map((value) => ({ value, label: t('mobile.attendanceQr.minutes', { minutes: value }) }))}
        value={duration}
        onChange={setDuration}
      />
      <ChoiceChips
        label={t('mobile.attendanceQr.classCode.lateAfter')}
        hint={t('mobile.attendanceQr.classCode.lateAfterHint')}
        options={LATE_AFTER_CHOICES.map((value) => ({ value, label: value === 0 ? t('mobile.attendanceQr.classCode.nobodyLate') : t('mobile.attendanceQr.minutes', { minutes: value }) }))}
        value={lateAfter}
        onChange={setLateAfter}
      />

      {failureKey ? (
        <Notice tone="danger" accessibilityRole="alert">
          {t(`mobile.attendanceQr.classCode.failure.${failureKey}`)}
        </Notice>
      ) : error ? (
        <ProblemBanner error={error} fallbackTitle={t('mobile.attendanceQr.classCode.failure.title')} fallbackBody={t('mobile.attendanceQr.classCode.failure.body')} />
      ) : null}

      <Button label={t('mobile.attendanceQr.classCode.show')} onPress={() => void open()} loading={opening} />
    </View>
  );
}

function Shown({ schoolId, className, session, onClosed }: { schoolId: string; className: string; session: QrSessionView; onClosed: () => void }) {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const { locale } = usePreferences();
  const slotLabel = useSlotLabel();
  const queryClient = useQueryClient();
  const [closing, setClosing] = useState(false);
  const [error, setError] = useState<unknown>(null);
  const [stopped, setStopped] = useState(false);

  function confirmClose() {
    Alert.alert(t('mobile.attendanceQr.classCode.closeTitle'), t('mobile.attendanceQr.classCode.closeBody'), [
      { text: t('common.cancel'), style: 'cancel' },
      { text: t('mobile.attendanceQr.classCode.close'), style: 'destructive', onPress: () => void close() },
    ]);
  }

  async function close() {
    setClosing(true);
    setError(null);
    try {
      await closeSession(schoolId, session.id);
      queryClient.removeQueries({ queryKey: sessionKey(schoolId, session.id) });
      onClosed();
    } catch (failure) {
      setError(failure);
    } finally {
      setClosing(false);
    }
  }

  return (
    <View style={{ gap: spacing[4] }}>
      <View style={{ gap: spacing[1], alignItems: 'center' }}>
        <Text variant="title2" style={{ textAlign: 'center' }}>
          {className}
        </Text>
        <Text variant="callout" tone="muted" style={{ textAlign: 'center' }}>
          {t('mobile.attendanceQr.classCode.shownFor', { slot: slotLabel(session.slot ?? 'DAY'), until: formatClock(session.closesAt, locale, session.timeZone) })}
        </Text>
      </View>

      <CodeDisplay schoolId={schoolId} sessionId={session.id} onStopped={() => setStopped(true)} />

      <LiveList schoolId={schoolId} sessionId={session.id} timeZone={session.timeZone} active={!stopped} />

      {error ? <ProblemBanner error={error} fallbackTitle={t('mobile.attendanceQr.classCode.closeFailedTitle')} fallbackBody={t('mobile.attendanceQr.classCode.closeFailedBody')} /> : null}
      <Button variant={stopped ? 'primary' : 'destructive'} label={t(stopped ? 'common.back' : 'mobile.attendanceQr.classCode.close')} onPress={stopped ? onClosed : confirmClose} loading={closing} />
    </View>
  );
}
