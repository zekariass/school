import { Stack, router, useLocalSearchParams } from 'expo-router';
import { useEffect, useRef, useState } from 'react';
import { ActivityIndicator, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { ResultBanner } from '@/components/attendance-qr/result-banner';
import { ScannerCamera } from '@/components/attendance-qr/lazy';
import { TONE_STYLE } from '@/components/attendance-qr/tone-style';
import { ScreenBand } from '@/components/band';
import { Button, EmptyState, Screen, Text } from '@/components/ui';
import { ApiRequestError } from '@/lib/api-error';
import { useMe } from '@/lib/auth/use-me';
import { staffManagerSchools } from '@/lib/attendance-qr/access';
import type { OwnKey, ScanKey } from '@/lib/attendance-qr/labels';
import { registerAttendanceQrWiper } from '@/lib/attendance-qr/memory';
import { canScanStaffCards } from '@/lib/attendance-qr/methods';
import { refusalKey } from '@/lib/attendance-qr/online';
import { useQrMethods } from '@/lib/attendance-qr/queries';
import { scanStaffCard } from '@/lib/attendance-qr/requests';
import { describeCardScan, type ScannedPerson, type Tone } from '@/lib/attendance-qr/results';
import { qrText } from '@/lib/attendance-qr/text';
import { CARD_DEDUPE_MS, SCAN_COOLDOWN_MS, ScanDeduper, classifyScan, systemNow } from '@/lib/attendance-qr/scan-input';
import { playFeedback } from '@/lib/points/feedback';
import { newOpId } from '@/lib/points/op-id';
import { useAppTheme } from '@/lib/theme/theme-provider';
import { useReduceMotion } from '@/lib/use-reduce-motion';

interface Line {
  readonly id: string;
  readonly tone: Tone;
  readonly key: ScanKey | OwnKey;
  readonly name: string | null;
  readonly person: ScannedPerson | null;
  readonly seconds: number | null;
}

const MAX_LINES = 40;

/**
 * "Scan staff cards" (a staff-attendance manager): the manager's phone reads a staff member's printed card and the staff
 * record of today is written under the staff-attendance rules (PRESENT only, one per day, never overwritten). **Online only**,
 * like all staff attendance: nothing is queued or kept. The answer shows the first name and picture the API returned, and for
 * an unknown card only the short, uniform sentence.
 */
export default function StaffCardsScreen() {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const params = useLocalSearchParams<{ schoolId?: string }>();
  const me = useMe();
  const reduceMotion = useReduceMotion();
  const schools = staffManagerSchools(me.data);
  const school = schools.find((candidate) => candidate.schoolId === params.schoolId) ?? schools[0];
  const methods = useQrMethods(school?.schoolId);
  const [lines, setLines] = useState<Line[]>([]);
  const [paused, setPaused] = useState(false);
  const [deduper] = useState(() => new ScanDeduper(CARD_DEDUPE_MS, systemNow));
  const cooldown = useRef<ReturnType<typeof setTimeout> | null>(null);

  useEffect(() => {
    const unregister = registerAttendanceQrWiper(() => {
      setLines([]);
      deduper.clear();
    });
    return () => {
      unregister();
      if (cooldown.current) clearTimeout(cooldown.current);
    };
  }, [deduper]);

  function push(line: Line) {
    setLines((previous) => [line, ...previous].slice(0, MAX_LINES));
    playFeedback(TONE_STYLE[line.tone].feedback, reduceMotion);
    setPaused(true);
    if (cooldown.current) clearTimeout(cooldown.current);
    cooldown.current = setTimeout(() => setPaused(false), SCAN_COOLDOWN_MS);
  }

  async function onRead(data: string) {
    if (!school) return;
    const scan = classifyScan(data);
    const id = newOpId();
    if (scan.kind !== 'card') {
      if (deduper.accept(scan.kind)) push({ id, tone: scan.kind === 'rotating' ? 'warning' : 'error', key: scan.kind === 'rotating' ? 'scan.notACard' : 'scan.unknown', name: null, person: null, seconds: null });
      return;
    }
    if (!deduper.accept(scan.token)) return;
    try {
      const answer = await scanStaffCard(school.schoolId, scan.token, id);
      if (answer.kind === 'result') {
        const view = describeCardScan(answer.outcome);
        push({ id, tone: view.tone, key: view.key, name: answer.outcome.person?.firstName ?? null, person: answer.outcome.person, seconds: null });
      } else if (answer.kind === 'throttled') {
        push({ id, tone: 'warning', key: 'own.rateLimited', name: null, person: null, seconds: answer.retryAfterSeconds ?? 30 });
      } else {
        push({ id, tone: 'error', key: refusalKey(answer), name: null, person: null, seconds: null });
      }
    } catch (error) {
      deduper.release(scan.token);
      push({ id, tone: 'warning', key: error instanceof ApiRequestError && error.status === undefined ? 'own.offline' : 'own.failed', name: null, person: null, seconds: null });
    }
  }

  const header = <Stack.Screen options={{ title: t('mobile.attendanceQr.staffCards.title') }} />;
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
  if (methods.known && !canScanStaffCards(methods)) {
    return (
      <Screen edges={['bottom']}>
        {header}
        <EmptyState icon={{ ios: 'qrcode.viewfinder', android: 'qr_code_scanner' }} title={t('mobile.attendanceQr.staffCards.offTitle')} body={t('mobile.attendanceQr.staffCards.offBody')}>
          <Button variant="secondary" label={t('common.back')} onPress={() => router.back()} />
        </EmptyState>
      </Screen>
    );
  }

  const latest = lines[0];
  return (
    <Screen scroll edges={['bottom']} contentStyle={{ gap: spacing[4] }}>
      {header}
      <ScreenBand title={t('mobile.attendanceQr.staffCards.title')} subtitle={t('mobile.attendanceQr.staffCards.onlineNote')} />
      <ScannerCamera
        onRead={(data) => void onRead(data)}
        label={t('mobile.attendanceQr.scanner.cameraLabel')}
        explanation={t('mobile.attendanceQr.staffCards.permissionBody')}
        frameColor={latest ? TONE_STYLE[latest.tone].accent(colors) : undefined}
        paused={paused}
        hint={t('mobile.attendanceQr.scanner.hint')}
      />
      {lines.length > 0 ? (
        <View style={{ gap: spacing[2] }}>
          {lines.map((line) => (
            <ResultBanner key={line.id} size={line === latest ? 'large' : 'row'} tone={line.tone} message={qrText(t, line.key, { name: line.name ?? '', seconds: line.seconds ?? 0 })} person={line.person} />
          ))}
        </View>
      ) : (
        <Text tone="muted">{t('mobile.attendanceQr.scanner.empty')}</Text>
      )}
    </Screen>
  );
}
