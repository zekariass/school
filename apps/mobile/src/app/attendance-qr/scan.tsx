import { Stack, router, useLocalSearchParams } from 'expo-router';
import { useEffect, useRef, useState } from 'react';
import { View } from 'react-native';
import { useTranslations } from 'use-intl';

import { ResultBanner } from '@/components/attendance-qr/result-banner';
import { ScannerCamera } from '@/components/attendance-qr/lazy';
import { TONE_STYLE } from '@/components/attendance-qr/tone-style';
import { ScreenBand } from '@/components/band';
import { Button, EmptyState, Screen, Text } from '@/components/ui';
import { ApiRequestError } from '@/lib/api-error';
import { useMe } from '@/lib/auth/use-me';
import { staffMemberSchools, studentSchools } from '@/lib/attendance-qr/access';
import type { OwnKey } from '@/lib/attendance-qr/labels';
import { registerAttendanceQrWiper } from '@/lib/attendance-qr/memory';
import { refusalKey, type OnlineAnswer } from '@/lib/attendance-qr/online';
import { checkInOwn } from '@/lib/attendance-qr/requests';
import { describeOwnCheckin, type Tone } from '@/lib/attendance-qr/results';
import { qrText } from '@/lib/attendance-qr/text';
import { CODE_DEDUPE_MS, SCAN_COOLDOWN_MS, ScanDeduper, classifyScan, systemNow } from '@/lib/attendance-qr/scan-input';
import { playFeedback } from '@/lib/points/feedback';
import { useAppTheme } from '@/lib/theme/theme-provider';
import { useReduceMotion } from '@/lib/use-reduce-motion';

interface Shown {
  readonly tone: Tone;
  /** Catalog key after `mobile.attendanceQr.`. */
  readonly key: OwnKey;
  readonly minutes: number | null;
  readonly seconds: number | null;
  /** The check-in is done: the camera stops. */
  readonly done: boolean;
}

/**
 * "Scan the class code" (a student) and "Scan the staff code" (a staff member): the camera reads the rotating code on the
 * teacher's or manager's screen and the person's own check-in is sent at once. **Online only** (there is no offline queue
 * for a person's own check-in: the code expires in seconds), and one answer, in plain words. A student sees nothing about
 * anybody else: no names, no class list. The camera asks for permission only here, after the explanation. The code that was
 * read is used for the one request and is not kept. Which school it is for is not in the QR: the person's own schools are
 * tried one by one (a code of another school answers "not found", nothing more).
 */
export default function CheckInScanScreen() {
  const t = useTranslations();
  const { colors } = useAppTheme();
  const params = useLocalSearchParams<{ as?: string }>();
  const staff = params.as === 'staff';
  const me = useMe();
  const reduceMotion = useReduceMotion();
  const schools = staff ? staffMemberSchools(me.data) : studentSchools(me.data);
  const [shown, setShown] = useState<Shown | null>(null);
  const [busy, setBusy] = useState(false);
  const [deduper] = useState(() => new ScanDeduper(CODE_DEDUPE_MS, systemNow));
  const inFlight = useRef(false);
  const cooldown = useRef<ReturnType<typeof setTimeout> | null>(null);
  const [paused, setPaused] = useState(false);

  useEffect(() => {
    const unregister = registerAttendanceQrWiper(() => {
      setShown(null);
      deduper.clear();
    });
    return () => {
      unregister();
      if (cooldown.current) clearTimeout(cooldown.current);
    };
  }, [deduper]);

  function show(view: Shown) {
    setShown(view);
    playFeedback(TONE_STYLE[view.tone].feedback, reduceMotion);
    if (!view.done) {
      setPaused(true);
      if (cooldown.current) clearTimeout(cooldown.current);
      cooldown.current = setTimeout(() => setPaused(false), SCAN_COOLDOWN_MS);
    }
  }

  async function submit(sessionId: string, code: string) {
    // Each of the person's own schools in turn; a school that cannot see the session answers 404 and the next is tried.
    let last: OnlineAnswer = { kind: 'not-found' };
    for (const school of schools) {
      try {
        last = await checkInOwn(school.schoolId, sessionId, code);
      } catch (error) {
        const offline = error instanceof ApiRequestError && error.status === undefined;
        show({ tone: 'warning', key: offline ? 'own.offline' : 'own.failed', minutes: null, seconds: null, done: false });
        return;
      }
      if (last.kind !== 'not-found') break;
    }
    if (last.kind === 'result') {
      const view = describeOwnCheckin(last.outcome);
      const done = last.outcome.result === 'ACCEPTED' || last.outcome.result === 'REJECTED_DUPLICATE';
      show({ ...view, minutes: last.outcome.minutesLate, seconds: null, done });
    } else if (last.kind === 'throttled') {
      show({ tone: 'warning', key: 'own.rateLimited', minutes: null, seconds: last.retryAfterSeconds ?? 30, done: false });
    } else {
      show({ tone: 'error', key: refusalKey(last), minutes: null, seconds: null, done: false });
    }
  }

  async function onRead(data: string) {
    if (inFlight.current || shown?.done) return;
    const scan = classifyScan(data);
    if (scan.kind !== 'rotating') {
      if (deduper.accept('not-a-code')) show({ tone: 'warning', key: 'own.notACode', minutes: null, seconds: null, done: false });
      return;
    }
    if (!deduper.accept(`${scan.sessionId}.${scan.code}`)) return;
    inFlight.current = true;
    setBusy(true);
    try {
      await submit(scan.sessionId, scan.code);
    } finally {
      inFlight.current = false;
      setBusy(false);
    }
  }

  const header = <Stack.Screen options={{ title: t(staff ? 'mobile.attendanceQr.checkIn.staffTitle' : 'mobile.attendanceQr.checkIn.title') }} />;

  if (me.isPending) return <Screen edges={['bottom']}>{header}</Screen>;
  if (schools.length === 0) {
    return (
      <Screen edges={['bottom']}>
        {header}
        <EmptyState icon={{ ios: 'qrcode.viewfinder', android: 'qr_code_scanner' }} title={t('mobile.attendanceQr.checkIn.noSchoolTitle')} body={t('mobile.attendanceQr.checkIn.noSchoolBody')}>
          <Button variant="secondary" label={t('common.back')} onPress={() => router.back()} />
        </EmptyState>
      </Screen>
    );
  }

  const frame = shown ? TONE_STYLE[shown.tone].accent(colors) : undefined;
  return (
    <Screen scroll edges={['bottom']} contentStyle={{ gap: 16 }}>
      {header}
      <ScreenBand
        title={t(staff ? 'mobile.attendanceQr.checkIn.staffTitle' : 'mobile.attendanceQr.checkIn.title')}
        subtitle={t(staff ? 'mobile.attendanceQr.checkIn.staffSubtitle' : 'mobile.attendanceQr.checkIn.subtitle')}
      />
      {shown?.done ? null : (
        <ScannerCamera
          onRead={(data) => void onRead(data)}
          label={t('mobile.attendanceQr.checkIn.cameraLabel')}
          explanation={t(staff ? 'mobile.attendanceQr.checkIn.staffPermissionBody' : 'mobile.attendanceQr.checkIn.permissionBody')}
          frameColor={frame}
          paused={paused || busy}
          hint={t('mobile.attendanceQr.checkIn.hint')}
        />
      )}
      {busy ? <Text variant="callout" tone="muted" style={{ textAlign: 'center' }}>{t('mobile.attendanceQr.checkIn.sending')}</Text> : null}
      {shown ? (
        <View>
          <ResultBanner tone={shown.tone} message={qrText(t, shown.key, { minutes: shown.minutes ?? 0, seconds: shown.seconds ?? 0 })} />
        </View>
      ) : null}
      {shown?.done ? <Button label={t('common.done')} onPress={() => router.back()} /> : null}
    </Screen>
  );
}
