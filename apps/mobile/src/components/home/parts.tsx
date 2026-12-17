import { SymbolView, type SymbolViewProps } from 'expo-symbols';
import { useCallback, useState } from 'react';
import { Pressable, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { useAnnounce } from '@/lib/a11y/use-announce';
import { isTransportFailure, problemOf } from '@/lib/api-error';
import { homeProblemOf, knownAgeBand, knownReason, knownStatus, statusTone, timeKey } from '@/lib/home/rules';
import type { HomeReason, HomeStatus, HomeTime } from '@/lib/home/types';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { useLessonTime } from '../lessons/parts';
import { Button, Sheet, Text } from '../ui';

/** "Payment is arranged directly with the tutor": on every home screen, so nobody looks for a price or a payment. */
export function PaymentNote() {
  const t = useTranslations();
  const { colors, radii, spacing } = useAppTheme();
  return (
    <View accessibilityRole="summary" style={{ flexDirection: 'row', gap: spacing[2], alignItems: 'flex-start', padding: spacing[3], borderRadius: radii.xl, backgroundColor: colors.accent }}>
      <SymbolView name={{ ios: 'info.circle', android: 'info', web: 'info' } as SymbolViewProps['name']} size={18} tintColor={colors.primary} />
      <Text variant="caption" style={{ flex: 1, color: colors.accentForeground }}>
        {t('mobile.home.payment.note')}
      </Text>
    </View>
  );
}

/**
 * The words of a refusal. A 404 is one sentence ("not available": the API never says why and neither does the screen), a 503 for
 * a missing address key says the address cannot be shared yet, no answer at all is the shared "no connection" sentence, and
 * everything else is the API's own sentence.
 */
export function useHomeProblemText(): (error: unknown, fallback: string) => string {
  const t = useTranslations();
  return useCallback(
    (error, fallback) => {
      const kind = homeProblemOf(error);
      if (kind === 'notAvailable') return t('mobile.home.problem.notAvailable');
      if (kind === 'keyMissing') return t('mobile.home.problem.keyMissing');
      const problem = problemOf(error);
      if (problem?.detail) return problem.detail;
      return isTransportFailure(error) ? t('mobile.network.noConnection') : fallback;
    },
    [t],
  );
}

/** A refusal shown beside the control that caused it, announced to a screen reader. */
export function InlineProblem({ error, fallback }: { error: unknown; fallback: string }) {
  const text = useHomeProblemText()(error, fallback);
  useAnnounce(text);
  return (
    <Text variant="caption" tone="destructive" accessibilityRole="alert" accessibilityLiveRegion="polite">
      {text}
    </Text>
  );
}

/** The chip of a request's state: the colour follows the tone, the meaning is always in the words. */
export function HomeStatusChip({ status }: { status: string | undefined }) {
  const t = useTranslations();
  const { colors, radii } = useAppTheme();
  const known: HomeStatus = knownStatus(status);
  const tone = statusTone(known);
  const color = tone === 'good' ? colors.success : tone === 'bad' ? colors.destructive : colors.mutedForeground;
  return (
    <View style={{ alignSelf: 'flex-start', borderRadius: radii.full, borderWidth: 1, borderColor: color, paddingHorizontal: 10, paddingVertical: 2 }}>
      <Text variant="caption" dense style={{ color }}>
        {t(`mobile.home.status.${known}`)}
      </Text>
    </View>
  );
}

export function useReasonText(): (code: string | undefined) => string {
  const t = useTranslations();
  return (code) => t(`mobile.home.reasons.${knownReason(code)}`);
}

export function useAgeBandText(): (band: string | undefined) => string {
  const t = useTranslations();
  return (band) => t(`mobile.home.ageBand.${knownAgeBand(band)}`);
}

/**
 * A list of lesson times in the person's own zone and calendar, with the zone named once under the list (a time is never
 * ambiguous). Used for the preferred, the proposed and the agreed times.
 */
export function TimesList({ times, label }: { times: readonly HomeTime[]; label: string }) {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const lessonTime = useLessonTime();
  if (times.length === 0) return null;
  const first = lessonTime(times[0]?.startsAt);
  return (
    <View accessibilityLabel={label} style={{ gap: spacing[1] }}>
      <Text variant="label">{label}</Text>
      {times.map((time) => (
        <Text key={timeKey(time)}>{`${lessonTime(time.startsAt).when} · ${t('mobile.home.times.minutes', { minutes: time.durationMinutes ?? 0 })}`}</Text>
      ))}
      <Text variant="caption">{first.zone}</Text>
    </View>
  );
}

/** Times to tick: all ticked by default; each is a checkbox of at least 44 points. */
export function TimeChoice({ legend, times, selected, onToggle }: { legend: string; times: readonly HomeTime[]; selected: ReadonlySet<string>; onToggle: (key: string) => void }) {
  const t = useTranslations();
  const { colors, radii, spacing, minTouchTarget } = useAppTheme();
  const lessonTime = useLessonTime();
  return (
    <View accessibilityLabel={legend} style={{ gap: spacing[2] }}>
      <Text variant="label">{legend}</Text>
      {times.map((time) => {
        const key = timeKey(time);
        const on = selected.has(key);
        const label = `${lessonTime(time.startsAt).when} · ${t('mobile.home.times.minutes', { minutes: time.durationMinutes ?? 0 })}`;
        return (
          <Pressable
            key={key}
            accessibilityRole="checkbox"
            accessibilityLabel={label}
            accessibilityState={{ checked: on }}
            onPress={() => onToggle(key)}
            style={{ minHeight: minTouchTarget, flexDirection: 'row', alignItems: 'center', gap: spacing[3], padding: spacing[3], borderRadius: radii.xl, borderWidth: 1, borderColor: on ? colors.primary : colors.border, backgroundColor: on ? colors.accent : colors.card }}>
            <View accessibilityElementsHidden importantForAccessibility="no-hide-descendants" style={{ width: 22, height: 22, borderRadius: 6, borderWidth: 2, borderColor: on ? colors.primary : colors.mutedForeground, backgroundColor: on ? colors.primary : 'transparent', alignItems: 'center', justifyContent: 'center' }}>
              {on ? <SymbolView name={{ ios: 'checkmark', android: 'check', web: 'check' } as SymbolViewProps['name']} size={14} tintColor={colors.primaryForeground} /> : null}
            </View>
            <Text style={{ flex: 1 }}>{label}</Text>
          </Pressable>
        );
      })}
      <Text variant="caption">{lessonTime(times[0]?.startsAt).zone}</Text>
    </View>
  );
}

/**
 * An action that asks for a reason from a closed list, then confirms: the button opens a sheet with the reasons as radio rows
 * and the confirm button. The sheet's reason is state of this component only; a failure is shown inside the sheet in the API's words.
 */
export function ReasonAction({
  label,
  title,
  description,
  confirmLabel,
  codes,
  destructive = true,
  run,
  onDone,
}: {
  label: string;
  title: string;
  description?: string | undefined;
  confirmLabel: string;
  codes: readonly HomeReason[];
  destructive?: boolean;
  run: (code: HomeReason) => Promise<unknown>;
  onDone: () => void;
}) {
  const t = useTranslations();
  const { colors, radii, spacing, minTouchTarget } = useAppTheme();
  const reasonText = useReasonText();
  const [open, setOpen] = useState(false);
  const [code, setCode] = useState<HomeReason | null>(null);
  const [pending, setPending] = useState(false);
  const [error, setError] = useState<unknown>(null);

  const close = () => {
    setOpen(false);
    setCode(null);
    setError(null);
  };
  const confirm = async () => {
    if (!code || pending) return;
    setPending(true);
    setError(null);
    try {
      await run(code);
      setPending(false);
      close();
      onDone();
    } catch (failure) {
      setPending(false);
      setError(failure);
    }
  };

  return (
    <>
      <Button variant={destructive ? 'destructive' : 'ghost'} label={label} onPress={() => setOpen(true)} />
      {open ? (
        <Sheet visible title={title} onClose={close}>
          {description ? <Text>{description}</Text> : null}
          <View accessibilityRole="radiogroup" accessibilityLabel={t('mobile.home.action.reason')} style={{ gap: spacing[2] }}>
            {codes.map((candidate) => {
              const on = candidate === code;
              return (
                <Pressable
                  key={candidate}
                  accessibilityRole="radio"
                  accessibilityLabel={reasonText(candidate)}
                  accessibilityState={{ selected: on }}
                  onPress={() => setCode(candidate)}
                  style={{ minHeight: minTouchTarget, justifyContent: 'center', paddingHorizontal: spacing[4], borderRadius: radii.xl, borderWidth: 1, borderColor: on ? colors.primary : colors.border, backgroundColor: on ? colors.accent : colors.card }}>
                  <Text>{reasonText(candidate)}</Text>
                </Pressable>
              );
            })}
          </View>
          {error ? <InlineProblem error={error} fallback={t('mobile.home.action.failed')} /> : null}
          <Button variant={destructive ? 'destructive' : 'primary'} label={confirmLabel} disabled={!code} loading={pending} onPress={() => void confirm()} />
          <Button variant="ghost" label={t('common.cancel')} onPress={close} />
        </Sheet>
      ) : null}
    </>
  );
}
