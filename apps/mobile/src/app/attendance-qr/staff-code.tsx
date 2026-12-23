import { useQueryClient } from '@tanstack/react-query';
import { Stack, router, useLocalSearchParams } from 'expo-router';
import { useRef, useState } from 'react';
import { ActivityIndicator, Alert, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { ChoiceChips } from '@/components/attendance-qr/choice-chips';
import { CodeDisplay } from '@/components/attendance-qr/lazy';
import { LiveList } from '@/components/attendance-qr/live-list';
import { ProblemBanner } from '@/components/problem-banner';
import { ScreenBand } from '@/components/band';
import { Button, Card, EmptyState, Notice, Screen, Text } from '@/components/ui';
import { ApiRequestError, problemOf } from '@/lib/api-error';
import { useMe } from '@/lib/auth/use-me';
import { membershipCampusIds, staffManagerSchools } from '@/lib/attendance-qr/access';
import { sessionKey } from '@/lib/attendance-qr/keys';
import { canShowStaffCode } from '@/lib/attendance-qr/methods';
import { useQrMethods } from '@/lib/attendance-qr/queries';
import { closeSession, openStaffSession } from '@/lib/attendance-qr/requests';
import { DEFAULT_STAFF_DURATION, LATE_AFTER_CHOICES, STAFF_DURATIONS, openFailure, openStaffRequest, type QrSessionView } from '@/lib/attendance-qr/session-model';
import { formatClock } from '@/lib/attendance-qr/time';
import { newOpId } from '@/lib/points/op-id';
import { usePreferences } from '@/lib/preferences/preferences-provider';
import { isUuid } from '@/lib/sync/types';
import { useAppTheme } from '@/lib/theme/theme-provider';

/**
 * "Show staff code" (a staff-attendance manager): opens a rotating code for the staff of a campus (or the whole school) for
 * today and shows it like the class code (`CodeDisplay`); staff scan it with their own app, and the live list shows who
 * checked in, with LATE badges. Who may open one is `school.staff_attendance.manage` (from `/me`; the API checks again).
 * There is no school-scoped list of campuses (only the platform console has one), so the choice is the whole school or the
 * campus the manager is a member of.
 */
export default function StaffCodeScreen() {
  const t = useTranslations();
  const { spacing, colors } = useAppTheme();
  const params = useLocalSearchParams<{ schoolId?: string }>();
  const me = useMe();
  const schools = staffManagerSchools(me.data);
  const school = schools.find((candidate) => candidate.schoolId === params.schoolId) ?? schools[0];
  const methods = useQrMethods(school?.schoolId);
  const [session, setSession] = useState<QrSessionView | null>(null);
  const header = <Stack.Screen options={{ title: t('mobile.attendanceQr.staffCode.title') }} />;

  if (me.isPending) {
    return (
      <Screen edges={['bottom']}>
        {header}
        <ActivityIndicator color={colors.primary} />
      </Screen>
    );
  }
  if (!school) {
    return (
      <Screen edges={['bottom']}>
        {header}
        <EmptyState icon={{ ios: 'lock.fill', android: 'lock' }} title={t('mobile.attendance.staff.noSchools.title')} body={t('mobile.attendance.staff.noSchools.body')} />
      </Screen>
    );
  }
  if (methods.known && !canShowStaffCode(methods)) {
    return (
      <Screen edges={['bottom']}>
        {header}
        <EmptyState icon={{ ios: 'qrcode', android: 'qr_code_2' }} title={t('mobile.attendanceQr.staffCode.offTitle')} body={t('mobile.attendanceQr.staffCode.offBody')}>
          <Button variant="secondary" label={t('common.back')} onPress={() => router.back()} />
        </EmptyState>
      </Screen>
    );
  }
  return (
    <Screen scroll edges={['bottom']} contentStyle={{ gap: spacing[5] }}>
      {header}
      <ScreenBand title={t('mobile.attendanceQr.staffCode.title')} />
      {session ? (
        <Shown schoolId={school.schoolId} schoolName={school.schoolName} session={session} onClosed={() => router.back()} />
      ) : (
        <Setup schoolId={school.schoolId} schoolName={school.schoolName} campusIds={membershipCampusIds(me.data, school.schoolId)} onOpened={setSession} />
      )}
    </Screen>
  );
}

function Setup({ schoolId, schoolName, campusIds, onOpened }: { schoolId: string; schoolName: string; campusIds: readonly string[]; onOpened: (session: QrSessionView) => void }) {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const queryClient = useQueryClient();
  const [campusId, setCampusId] = useState<string | null>(null);
  const [duration, setDuration] = useState<number>(DEFAULT_STAFF_DURATION);
  const [lateAfter, setLateAfter] = useState<number | null>(null);
  const [opening, setOpening] = useState(false);
  const [error, setError] = useState<unknown>(null);
  const attempt = useRef<{ key: string; choice: string } | null>(null);
  const myCampus = campusIds.find((id) => isUuid(id)) ?? null;

  async function open() {
    const body = openStaffRequest({ campusId, durationMinutes: duration, lateAfterMinutes: lateAfter });
    const choice = JSON.stringify(body);
    if (attempt.current?.choice !== choice) attempt.current = { key: newOpId(), choice };
    setOpening(true);
    setError(null);
    try {
      const opened = await openStaffSession(schoolId, body, attempt.current.key);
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
  const failureKey = failure === 'methodOff' ? 'methodOff' : failure === 'schoolNotActive' ? 'schoolNotActive' : failure === 'forbidden' ? 'forbidden' : null;

  return (
    <View style={{ gap: spacing[4] }}>
      <Card>
        <Text variant="heading">{t('mobile.attendanceQr.staffCode.setupTitle', { school: schoolName })}</Text>
        <Text variant="callout" tone="muted">
          {t('mobile.attendanceQr.staffCode.setupBody')}
        </Text>
      </Card>
      {myCampus ? (
        <ChoiceChips
          label={t('mobile.attendanceQr.staffCode.campus')}
          hint={t('mobile.attendanceQr.staffCode.campusHint')}
          options={[
            { value: null as string | null, label: t('mobile.attendanceQr.staffCode.wholeSchool') },
            { value: myCampus as string | null, label: t('mobile.attendanceQr.staffCode.myCampus') },
          ]}
          value={campusId}
          onChange={setCampusId}
        />
      ) : null}
      <ChoiceChips
        label={t('mobile.attendanceQr.staffCode.duration')}
        options={STAFF_DURATIONS.map((value) => ({ value, label: t('mobile.attendanceQr.minutes', { minutes: value }) }))}
        value={duration}
        onChange={setDuration}
      />
      <ChoiceChips
        label={t('mobile.attendanceQr.classCode.lateAfter')}
        hint={t('mobile.attendanceQr.staffCode.lateAfterHint')}
        options={[
          { value: null as number | null, label: t('mobile.attendanceQr.staffCode.schoolDefault') },
          ...LATE_AFTER_CHOICES.map((value) => ({ value: value as number | null, label: value === 0 ? t('mobile.attendanceQr.classCode.nobodyLate') : t('mobile.attendanceQr.minutes', { minutes: value }) })),
        ]}
        value={lateAfter}
        onChange={setLateAfter}
      />
      {failureKey ? (
        <Notice tone="danger" accessibilityRole="alert">
          {t(`mobile.attendanceQr.staffCode.failure.${failureKey}`)}
        </Notice>
      ) : error ? (
        <ProblemBanner error={error} fallbackTitle={t('mobile.attendanceQr.classCode.failure.title')} fallbackBody={t('mobile.attendanceQr.classCode.failure.body')} />
      ) : null}
      <Button label={t('mobile.attendanceQr.staffCode.show')} onPress={() => void open()} loading={opening} />
    </View>
  );
}

function Shown({ schoolId, schoolName, session, onClosed }: { schoolId: string; schoolName: string; session: QrSessionView; onClosed: () => void }) {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const { locale } = usePreferences();
  const queryClient = useQueryClient();
  const [closing, setClosing] = useState(false);
  const [error, setError] = useState<unknown>(null);
  const [stopped, setStopped] = useState(false);

  function confirmClose() {
    Alert.alert(t('mobile.attendanceQr.classCode.closeTitle'), t('mobile.attendanceQr.staffCode.closeBody'), [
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
          {schoolName}
        </Text>
        <Text variant="callout" tone="muted" style={{ textAlign: 'center' }}>
          {t('mobile.attendanceQr.staffCode.shownUntil', { until: formatClock(session.closesAt, locale, session.timeZone) })}
        </Text>
      </View>
      <CodeDisplay schoolId={schoolId} sessionId={session.id} onStopped={() => setStopped(true)} />
      <LiveList schoolId={schoolId} sessionId={session.id} timeZone={session.timeZone} active={!stopped} />
      {error ? <ProblemBanner error={error} fallbackTitle={t('mobile.attendanceQr.classCode.closeFailedTitle')} fallbackBody={t('mobile.attendanceQr.classCode.closeFailedBody')} /> : null}
      <Button variant={stopped ? 'primary' : 'destructive'} label={t(stopped ? 'common.back' : 'mobile.attendanceQr.classCode.close')} onPress={stopped ? onClosed : confirmClose} loading={closing} />
    </View>
  );
}
