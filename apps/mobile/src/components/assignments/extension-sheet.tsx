import { useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { Alert, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { problemOf } from '@/lib/api-error';
import { EXTENSION_REASONS, QUICK_DAYS, extensionBody, initialPick, pickAfter, pickProblem } from '@/lib/assignments/deadline';
import { QUICK_LABEL, REASON_LABEL } from '@/lib/assignments/labels';
import { needsConnection } from '@/lib/assignments/model';
import { refreshAssignments } from '@/lib/assignments/queries';
import { deleteExtension, putExtension } from '@/lib/assignments/requests';
import type { Assignment, Extension, ExtensionReason, ExtensionTarget } from '@/lib/assignments/types';
import { formatCivilDate } from '@/lib/calendar/format-instant';
import { useFormatInstant } from '@/lib/calendar/use-format-instant';
import { clockText, stepDate, stepMinutes } from '@/lib/feed/schedule';
import { useClock } from '@/lib/feed/use-clock';
import { usePreferences } from '@/lib/preferences/preferences-provider';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Chips } from '../feed/chips';
import { Stepper } from '../feed/schedule-picker';
import { Button, Sheet, Text } from '../ui';

/**
 * More time for one student or one group: a date and time on the school's clock (quick choices, then steppers) and a reason
 * from a fixed list. The API decides; its refusal is shown in its own words. Nothing of it is kept on the phone.
 */
export function ExtensionSheet({
  assignment,
  zone,
  name,
  target,
  existing,
  onClose,
}: {
  assignment: Assignment;
  zone: string;
  /** The student's name or the group's label (shown, never stored). */
  name: string;
  target: ExtensionTarget;
  existing: Extension | undefined;
  onClose: () => void;
}) {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const queryClient = useQueryClient();
  const { locale, calendar } = usePreferences();
  const formatInstant = useFormatInstant(zone);
  const now = useClock(15_000);
  const dueAt = assignment.dueAt!;
  const [pick, setPick] = useState(() => initialPick(dueAt, existing, zone, Date.now()));
  const [reason, setReason] = useState<ExtensionReason | ''>(existing?.reasonCode ?? '');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const problem = pickProblem(pick, dueAt, zone, now);

  async function run(call: () => Promise<unknown>) {
    if (busy) return;
    setBusy(true);
    setError(null);
    try {
      await call();
      await refreshAssignments(queryClient);
      onClose();
    } catch (failure) {
      setError(needsConnection(failure) ? t('mobile.assignments.review.offline') : (problemOf(failure)?.detail ?? t('mobile.assignments.review.failed')));
    } finally {
      setBusy(false);
    }
  }

  function remove(extension: Extension) {
    Alert.alert(t('mobile.assignments.extension.removeTitle'), t('mobile.assignments.extension.removeBody'), [
      { text: t('common.cancel'), style: 'cancel' },
      { text: t('mobile.assignments.extension.remove'), style: 'destructive', onPress: () => void run(() => deleteExtension(assignment.schoolId, assignment.id, extension.id)) },
    ]);
  }

  return (
    <Sheet visible onClose={onClose} title={t('mobile.assignments.extension.title', { name })}>
      <Text variant="caption">{t('mobile.assignments.extension.original', { when: formatInstant(dueAt) })}</Text>
      <Chips
        accessibilityLabel={t('mobile.assignments.extension.quick')}
        value=""
        onChange={(days) => setPick(pickAfter(dueAt, Number(days), zone, now))}
        chips={QUICK_DAYS.map((days) => ({ value: String(days), label: t(QUICK_LABEL[days]) }))}
      />
      <View style={{ gap: spacing[2] }}>
        <Stepper
          label={t('mobile.assignments.extension.date')}
          value={formatCivilDate(pick.date, { locale, calendar })}
          previousLabel={t('mobile.assignments.extension.dayBefore')}
          nextLabel={t('mobile.assignments.extension.dayAfter')}
          canPrevious
          canNext
          onPrevious={() => setPick(stepDate(pick, -1))}
          onNext={() => setPick(stepDate(pick, 1))}
        />
        <Stepper
          label={t('mobile.assignments.extension.time')}
          value={clockText(pick.minutes)}
          previousLabel={t('mobile.assignments.extension.earlier')}
          nextLabel={t('mobile.assignments.extension.later')}
          canPrevious
          canNext
          onPrevious={() => setPick(stepMinutes(pick, -1, 15))}
          onNext={() => setPick(stepMinutes(pick, 1, 15))}
        />
        <Text variant="caption">{t('mobile.assignments.extension.zone', { zone: zone.replace(/_/g, ' ') })}</Text>
      </View>
      <View style={{ gap: spacing[2] }}>
        <Text variant="label">{t('mobile.assignments.extension.reasonLabel')}</Text>
        <Chips<ExtensionReason | ''>
          accessibilityLabel={t('mobile.assignments.extension.reasonLabel')}
          value={reason}
          onChange={setReason}
          chips={EXTENSION_REASONS.map((value) => ({ value, label: t(REASON_LABEL[value]) }))}
        />
      </View>
      {problem ? (
        <Text variant="caption" tone="destructive" accessibilityLiveRegion="polite">
          {t(problem === 'past' ? 'mobile.assignments.extension.past' : 'mobile.assignments.extension.notLater')}
        </Text>
      ) : null}
      {error ? (
        <Text tone="destructive" accessibilityLiveRegion="polite">
          {error}
        </Text>
      ) : null}
      <Button
        label={t('mobile.assignments.extension.save')}
        loading={busy}
        disabled={!reason || !!problem}
        onPress={() => {
          if (reason) void run(() => putExtension(assignment.schoolId, assignment.id, extensionBody(target, pick, zone, reason, existing)));
        }}
      />
      {existing ? <Button variant="destructive" label={t('mobile.assignments.extension.remove')} onPress={() => remove(existing)} /> : null}
      <Button variant="ghost" label={t('common.cancel')} onPress={onClose} />
    </Sheet>
  );
}
