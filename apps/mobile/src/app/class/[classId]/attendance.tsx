import { useNetworkState } from 'expo-network';
import { Stack, router, useLocalSearchParams } from 'expo-router';
import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { ActivityIndicator, Alert, RefreshControl, ScrollView, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { useTranslations } from 'use-intl';

import { DateSwitcher } from '@/components/attendance/date-switcher';
import { PeriodPicker } from '@/components/attendance/period-picker';
import { RollRow } from '@/components/attendance/roll-row';
import { ClassQrButtons } from '@/components/attendance-qr/entries';
import { StudentSheet } from '@/components/attendance/student-sheet';
import { styleOf } from '@/components/attendance/status-style';
import { ProblemBanner } from '@/components/problem-banner';
import { QueueIndicator } from '@/components/sync/queue-indicator';
import { Button, Card, EmptyState, ListGroup, Notice, Sheet, Tag, Text, TextField, type TagProps } from '@/components/ui';
import { ScreenBand } from '@/components/band';
import { localDateIn } from '@/lib/attendance/dates';
import {
  countStatuses,
  editability,
  effectiveStudents,
  excusedByHint,
  rollTrust,
  type EffectiveStudent,
} from '@/lib/attendance/roll-model';
import { subjectChoice, subjectNameOf } from '@/lib/attendance/period';
import { useClassGroups, useClassSubjects } from '@/lib/attendance/use-class-lists';
import { useRoll } from '@/lib/attendance/use-roll';
import { useRollEditor } from '@/lib/attendance/use-roll-editor';
import { formatInstant } from '@/lib/calendar/format-instant';
import { useMe } from '@/lib/auth/use-me';
import { useMyClass } from '@/lib/people/queries';
import { usePreferences } from '@/lib/preferences/preferences-provider';
import { useAgeText } from '@/lib/sync/age-text';
import { isCivilDate } from '@/lib/sync/operations';
import { isUuid } from '@/lib/sync/types';
import { syncEngine, useAttentionOperations, usePendingOperations } from '@/lib/sync/runtime';
import { isRollOp, type AttendanceStatus } from '@/lib/sync/types';
import { useAppTheme } from '@/lib/theme/theme-provider';
import { SCREEN_INSET } from '@/lib/theme/layout';

/**
 * The teacher's quick roll. Everybody starts unmarked and one confirmed tap marks them all present; after that a tap
 * on a student cycles Present, Absent, Late, Excused, Left early. Every change is saved on the phone first and sent
 * as soon as the network allows, so it works in airplane mode, and the screen always says what is waiting.
 */
export default function ClassAttendance() {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const insets = useSafeAreaInsets();
  const { locale, calendar } = usePreferences();
  const ageText = useAgeText();
  const params = useLocalSearchParams<{ classId: string; date?: string; slot?: string; group?: string }>();
  const { classId } = params;
  const { cls } = useMyClass(classId);
  const schoolId = cls?.schoolId;
  const me = useMe();
  const network = useNetworkState();

  // Opened from "Open the roll" of an attendance problem: that day and slot, else the school's today.
  const [date, setDate] = useState<string | null>(params.date && isCivilDate(params.date) ? params.date : null);
  const [slot, setSlot] = useState<string | null>(params.slot && params.slot.length <= 10 ? params.slot : null);
  // An elective's roster: a saved group of the class (a filter on the roll, not a roll of its own).
  const [groupId, setGroupId] = useState<string | null>(params.group && isUuid(params.group) ? params.group : null);
  const [subjectDraft, setSubjectDraft] = useState<{ rollId: string; subjectId: string | null } | null>(null);
  const [now, setNow] = useState(() => Date.now());
  const [refreshing, setRefreshing] = useState(false);
  const [sheetFor, setSheetFor] = useState<string | null>(null);
  const [reasonOpen, setReasonOpen] = useState(false);
  const [reasonDraft, setReasonDraft] = useState('');
  // The edit that was asked for while the reason of an override was still missing: it goes through with the reason.
  const waitingForReason = useRef<
    { kind: 'tap'; student: EffectiveStudent } | { kind: 'set'; student: EffectiveStudent; status: AttendanceStatus; extra?: { minutesLate?: number | null; note?: string } } | { kind: 'all' } | null
  >(null);
  const [notice, setNotice] = useState<string | null>(null);

  useEffect(() => {
    const timer = setInterval(() => setNow(Date.now()), 30_000);
    return () => clearInterval(timer);
  }, []);

  const query = useRoll({ schoolId, classId, date, slot, groupId });
  const { roll } = query;
  const pending = usePendingOperations();
  const attention = useAttentionOperations();
  const subjects = useClassSubjects(schoolId, classId);
  const groups = useClassGroups(schoolId, classId);
  // The subject picked for a roll that does not exist yet; valid only for that date and slot.
  const rollId = roll ? `${roll.date}|${roll.slot}` : '';
  const subject = roll ? subjectChoice(roll, pending, subjectDraft?.rollId === rollId ? subjectDraft.subjectId : null) : { subjectId: null, locked: true, applicable: false };

  const students = useMemo(() => (roll ? effectiveStudents(roll, pending) : []), [roll, pending]);
  const counts = useMemo(() => countStatuses(students), [students]);
  const trust = roll && query.fetchedAt !== undefined ? rollTrust(query.fetchedAt, now, roll.synthetic, query.fromCache) : 'fresh';
  const mode = roll ? editability(roll, trust, now) : ({ kind: 'stale' } as const);
  const editor = useRollEditor({ roll, ownerId: me.data?.id, editability: mode, subjectId: subject.subjectId, groupId });
  const readOnly = mode.kind === 'locked' || mode.kind === 'stale';

  const issues = attention.filter((op) => isRollOp(op) && op.classId === classId).length;
  const sheetStudent = students.find((student) => student.studentId === sheetFor) ?? null;
  const today = roll ? localDateIn(roll.timeZone, now) : null;
  const offline = network.isConnected === false;

  const { tap, set } = editor;

  const askReason = useCallback((action: NonNullable<typeof waitingForReason.current>) => {
    waitingForReason.current = action;
    setReasonOpen(true);
  }, []);

  const onTap = useCallback(
    async (student: EffectiveStudent) => {
      const outcome = await tap(student);
      if (outcome === 'needs-reason') askReason({ kind: 'tap', student });
      else if (outcome === 'full') setNotice(t('mobile.attendance.errors.full'));
      else if (outcome === 'invalid') setNotice(t('mobile.attendance.errors.invalid'));
      else setNotice(null);
    },
    [tap, askReason, t],
  );
  const onChoose = useCallback(
    async (student: EffectiveStudent, status: AttendanceStatus) => {
      const outcome = await set(student, status);
      if (outcome === 'needs-reason') askReason({ kind: 'set', student, status });
    },
    [set, askReason],
  );
  const onDetails = useCallback(
    (student: EffectiveStudent) => {
      if (!readOnly) setSheetFor(student.studentId);
    },
    [readOnly],
  );

  /** The reason was given: it is kept for the next edits too, and the waiting edit goes through now. */
  function submitReason() {
    const reason = reasonDraft.trim();
    if (reason.length === 0) return;
    editor.setOverrideReason(reason);
    setReasonOpen(false);
    const action = waitingForReason.current;
    waitingForReason.current = null;
    if (!action) return;
    if (action.kind === 'tap') void tap(action.student, reason);
    else if (action.kind === 'set') void set(action.student, action.status, action.extra, reason);
    else void editor.markAllPresent(students, reason);
  }

  function confirmMarkAll() {
    const unmarked = counts.unmarked;
    if (unmarked === 0) return;
    const excused = excusedByHint(students);
    const body = [
      t('mobile.attendance.markAll.body', { count: unmarked }),
      excused > 0 ? t('mobile.attendance.markAll.excused', { count: excused }) : null,
    ]
      .filter(Boolean)
      .join('\n\n');
    Alert.alert(t('mobile.attendance.markAll.title'), body, [
      { text: t('common.cancel'), style: 'cancel' },
      {
        text: t('mobile.attendance.markAll.confirm'),
        onPress: () =>
          void editor.markAllPresent(students).then((result) => {
            if (result.outcome === 'needs-reason') askReason({ kind: 'all' });
            else if (result.outcome === 'full') setNotice(t('mobile.attendance.errors.full'));
          }),
      },
    ]);
  }

  async function refresh() {
    setRefreshing(true);
    try {
      await Promise.all([query.refetch(), syncEngine.flush(true)]);
    } finally {
      setRefreshing(false);
    }
  }

  const header = <Stack.Screen options={{ title: t('mobile.attendance.title') }} />;

  if (!cls && query.isPending) {
    return (
      <View style={{ flex: 1, backgroundColor: colors.background, padding: spacing[5], paddingHorizontal: SCREEN_INSET }}>
        {header}
        <ActivityIndicator color={colors.primary} />
      </View>
    );
  }
  if (!cls) {
    return (
      <View style={{ flex: 1, backgroundColor: colors.background, padding: spacing[5], paddingHorizontal: SCREEN_INSET }}>
        {header}
        <EmptyState icon={{ ios: 'questionmark.circle', android: 'help' }} title={t('mobile.classes.notFoundTitle')} body={t('mobile.classes.notFoundBody')}>
          <Button label={t('common.back')} onPress={() => router.back()} />
        </EmptyState>
      </View>
    );
  }

  const archived = cls.status === 'ARCHIVED';
  const bottomBar = !readOnly && !archived && roll && counts.unmarked > 0;

  return (
    <View style={{ flex: 1, backgroundColor: colors.background }}>
      {header}
      <ScrollView
        contentInsetAdjustmentBehavior="automatic"
        refreshControl={<RefreshControl refreshing={refreshing} onRefresh={() => void refresh()} tintColor={colors.primary} />}
        contentContainerStyle={{ paddingHorizontal: SCREEN_INSET, paddingTop: spacing[2], paddingBottom: (bottomBar ? 96 : spacing[6]) + insets.bottom, gap: spacing[3] }}>
        <ScreenBand title={t('mobile.attendance.title')} subtitle={cls.name} />
        {roll && today ? (
          <DateSwitcher
            date={roll.date}
            today={today}
            onDate={(next) => setDate(next === today ? null : next)}
            slots={roll.slots}
            periods={roll.periods}
            timeZone={roll.timeZone}
            slot={roll.slot}
            onSlot={(next) => setSlot(next === roll.slots[0] ? null : next)}
          />
        ) : null}

        {roll ? (
          <PeriodPicker
            subject={subject}
            subjectName={subjectNameOf(subject.subjectId, roll, subjects.data ?? [])}
            subjects={subjects.data ?? []}
            onSubject={(id) => setSubjectDraft({ rollId, subjectId: id })}
            groups={groups.data ?? []}
            groupId={groupId}
            onGroup={setGroupId}
          />
        ) : null}

        <StatusLine
          fetchedAt={query.fetchedAt}
          fromCache={query.fromCache}
          synthetic={roll?.synthetic ?? false}
          offline={offline}
          now={now}
          classId={classId!}
          loading={query.isFetching && !query.isPending}
        />

        {roll && today && roll.date === today && !archived ? (
          <ListGroup>
            <ClassQrButtons asRows schoolId={roll.schoolId} classId={classId!} slot={roll.slot} subject={subject.subjectId} />
          </ListGroup>
        ) : null}

        {issues > 0 ? (
          <Button
            variant="destructive"
            label={t('mobile.attendance.issues.banner', { count: issues })}
            accessibilityHint={t('mobile.attendance.issues.bannerHint')}
            onPress={() => router.push({ pathname: '/class/[classId]/attendance-issues', params: { classId: classId! } })}
          />
        ) : null}

        {roll && mode.kind === 'locked' ? (
          <Notice tone="warning" accessibilityRole="alert" title={t('mobile.attendance.lock.lockedTitle')}>
            {t('mobile.attendance.lock.lockedBody', { time: lockTime(roll.locksAt, roll.timeZone, locale, calendar) })}
          </Notice>
        ) : null}
        {roll && mode.kind === 'override' ? (
          <Notice tone="warning" accessibilityRole="alert" title={t('mobile.attendance.lock.overrideTitle')}>
            {t('mobile.attendance.lock.overrideBody', { time: lockTime(roll.locksAt, roll.timeZone, locale, calendar) })}
          </Notice>
        ) : null}
        {roll && mode.kind === 'stale' ? (
          <Notice tone="warning" accessibilityRole="alert" title={t('mobile.attendance.stale.title')}>
            {t('mobile.attendance.stale.body', { age: ageText(query.fetchedAt ?? now, now) })}
          </Notice>
        ) : null}
        {roll?.synthetic && mode.kind !== 'stale' ? (
          <Notice tone="info" accessibilityRole="alert" title={t('mobile.attendance.synthetic.title')}>
            {t('mobile.attendance.synthetic.body', { age: ageText(query.fetchedAt ?? now, now) })}
          </Notice>
        ) : null}
        {archived ? <Notice tone="neutral">{t('mobile.classes.archivedNote')}</Notice> : null}
        {notice ? (
          <Notice tone="danger" accessibilityRole="alert">
            {notice}
          </Notice>
        ) : null}

        {!roll && query.isPending ? <ActivityIndicator color={colors.primary} /> : null}
        {!roll && !query.isPending && query.isError ? (
          offline || (query.error as { status?: number } | null)?.status === undefined ? (
            <EmptyState
              icon={{ ios: 'wifi.slash', android: 'wifi_off' }}
              title={t('mobile.attendance.unavailable.title')}
              body={t('mobile.attendance.unavailable.body')}>
              <Button label={t('common.retry')} onPress={() => void query.refetch()} />
            </EmptyState>
          ) : (
            <ProblemBanner error={query.error} fallbackTitle={t('mobile.attendance.errors.loadTitle')} fallbackBody={t('mobile.attendance.errors.loadBody')} onRetry={() => void query.refetch()} />
          )
        ) : null}

        {roll && students.length === 0 ? (
          <EmptyState icon={{ ios: 'person.3', android: 'groups' }} title={t('mobile.classes.rosterEmptyTitle')} body={t('mobile.classes.rosterEmptyBody')} />
        ) : null}

        {roll && students.length > 0 ? (
          <>
            <Counts counts={counts} />
            {counts.unmarked === counts.total && !readOnly ? (
              <Card>
                <Text variant="heading">{t('mobile.attendance.start.title')}</Text>
                <Text variant="callout" tone="muted">
                  {t('mobile.attendance.start.body')}
                </Text>
              </Card>
            ) : null}
            <ListGroup>
              {students.map((student) => (
                <RollRow key={student.studentId} student={student} readOnly={readOnly} onTap={onTap} onDetails={onDetails} onChoose={onChoose} />
              ))}
            </ListGroup>
            {counts.unmarked === 0 ? <Text tone="muted" style={{ textAlign: 'center' }}>{t('mobile.attendance.allMarked')}</Text> : null}
          </>
        ) : null}
      </ScrollView>

      {bottomBar ? (
        <View
          style={{
            position: 'absolute',
            left: 0,
            right: 0,
            bottom: 0,
            paddingHorizontal: SCREEN_INSET,
            paddingTop: spacing[3],
            paddingBottom: Math.max(insets.bottom, spacing[3]),
            backgroundColor: colors.background,
            borderTopWidth: 1,
            borderTopColor: colors.border,
          }}>
          <Button label={t('mobile.attendance.markAll.button', { count: counts.unmarked })} onPress={confirmMarkAll} />
        </View>
      ) : null}

      <StudentSheet
        student={sheetStudent}
        onClose={() => setSheetFor(null)}
        onSave={(student, status, extra) => {
          void editor.set(student, status, extra).then((outcome) => {
            if (outcome === 'needs-reason') askReason({ kind: 'set', student, status, extra });
          });
        }}
      />

      <Sheet visible={reasonOpen} onClose={() => setReasonOpen(false)} title={t('mobile.attendance.lock.reasonTitle')}>
        <Text tone="muted">{t('mobile.attendance.lock.reasonBody')}</Text>
        <TextField
          label={t('mobile.attendance.lock.reasonLabel')}
          value={reasonDraft}
          onChangeText={setReasonDraft}
          maxLength={200}
          multiline
          autoFocus
        />
        <Button
          label={t('common.continue')}
          disabled={reasonDraft.trim().length === 0}
          onPress={submitReason}
        />
        <Button
          variant="ghost"
          label={t('common.cancel')}
          onPress={() => {
            waitingForReason.current = null;
            setReasonOpen(false);
          }}
        />
      </Sheet>
    </View>
  );
}

function lockTime(locksAt: string | null, timeZone: string, locale: string, calendar: 'gregorian' | 'ethiopian'): string {
  return locksAt ? formatInstant(locksAt, { locale, calendar, timeZone }) : '';
}

/**
 * The persistent "is my work safe?" line: what waits to be sent, else whether this is the phone's copy, else that
 * everything is sent. Offline shows beside it.
 */
function StatusLine({
  fetchedAt,
  fromCache,
  synthetic,
  offline,
  now,
  classId,
  loading,
}: {
  fetchedAt: number | undefined;
  fromCache: boolean;
  synthetic: boolean;
  offline: boolean;
  now: number;
  classId: string;
  loading: boolean;
}) {
  const t = useTranslations();
  const { colors, spacing } = useAppTheme();
  const ageText = useAgeText();
  const waiting = usePendingOperations().filter((op) => op.classId === classId).length;
  const age = fetchedAt !== undefined ? ageText(fetchedAt, now) : null;

  return (
    <View style={{ gap: spacing[2] }} accessibilityLiveRegion="polite">
      <View style={{ flexDirection: 'row', flexWrap: 'wrap', alignItems: 'center', gap: spacing[2] }}>
        {offline ? <Tag tone="warning" label={t('mobile.sync.offline')} /> : null}
        {waiting > 0 ? <QueueIndicator classId={classId} /> : <Tag tone="success" label={t('mobile.sync.allSent')} />}
        {loading ? <ActivityIndicator color={colors.primary} /> : null}
      </View>
      {fromCache && age ? <Text variant="caption">{synthetic ? t('mobile.sync.classListUpdated', { age }) : t('mobile.sync.savedCopy', { age })}</Text> : null}
    </View>
  );
}

const COUNT_TONES: Record<string, NonNullable<TagProps['tone']>> = { PRESENT: 'success', ABSENT: 'danger', LATE: 'warning', EXCUSED: 'info', LEFT_EARLY: 'primary' };

function Counts({ counts }: { counts: ReturnType<typeof countStatuses> }) {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const items: { status: AttendanceStatus | null; value: number }[] = [
    { status: 'PRESENT', value: counts.present },
    { status: 'ABSENT', value: counts.absent },
    { status: 'LATE', value: counts.late },
    { status: 'EXCUSED', value: counts.excused },
    { status: 'LEFT_EARLY', value: counts.leftEarly },
    { status: null, value: counts.unmarked },
  ];
  return (
    <View
      accessible
      accessibilityLabel={t('mobile.attendance.summary', {
        present: counts.present,
        absent: counts.absent,
        late: counts.late,
        excused: counts.excused,
        leftEarly: counts.leftEarly,
        unmarked: counts.unmarked,
      })}
      style={{ flexDirection: 'row', flexWrap: 'wrap', gap: spacing[2] }}>
      {items
        .filter((item) => item.value > 0 || item.status === 'PRESENT' || item.status === 'ABSENT')
        .map((item) => (
          <Tag key={item.status ?? 'none'} tone={item.status ? COUNT_TONES[item.status]! : 'neutral'} label={`${t(styleOf(item.status).labelKey)} ${item.value}`} />
        ))}
    </View>
  );
}
