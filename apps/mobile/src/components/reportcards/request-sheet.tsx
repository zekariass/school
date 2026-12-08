import { randomUUID } from 'expo-crypto';
import { useRef, useState } from 'react';
import { Pressable, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { useRequestTranscript } from '@/lib/reportcards/queries';
import { PURPOSES, PURPOSE_LABEL } from '@/lib/reportcards/model';
import type { TranscriptPurpose } from '@/lib/reportcards/types';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { ProblemBanner } from '../problem-banner';
import { Button, Sheet, Text } from '../ui';

/**
 * Asks the school for a transcript of one child (a student: their own). The person only picks what it is for; the school decides
 * everything else. One `Idempotency-Key` per user action: a retry of the same request (a dropped answer) reuses it, a different
 * purpose or a new request makes a new one. The sheet is mounted only while it is open, so nothing stays in its state.
 */
export function RequestSheet({
  schoolId,
  studentId,
  onClose,
  onSent,
}: {
  schoolId: string;
  studentId: string | undefined;
  onClose: () => void;
  onSent: () => void;
}) {
  const t = useTranslations();
  const { colors, radii, spacing, minTouchTarget } = useAppTheme();
  const [purpose, setPurpose] = useState<TranscriptPurpose | null>(null);
  const key = useRef(randomUUID());
  const send = useRequestTranscript(schoolId, studentId);

  function choose(next: TranscriptPurpose) {
    if (next !== purpose) key.current = randomUUID();
    setPurpose(next);
    send.reset();
  }

  async function submit() {
    if (!purpose) return;
    try {
      await send.mutateAsync({ purpose, idempotencyKey: key.current });
    } catch {
      // The failure is shown below from the mutation's own state, and the same key is kept for the retry.
      return;
    }
    key.current = randomUUID();
    onSent();
    onClose();
  }

  return (
    <Sheet visible onClose={onClose} title={t('mobile.reportcards.request.title')}>
      <Text>{t('mobile.reportcards.request.help')}</Text>
      <Text variant="label">{t('mobile.reportcards.request.purpose')}</Text>
      <View accessibilityRole="radiogroup" accessibilityLabel={t('mobile.reportcards.request.purpose')} style={{ gap: spacing[2] }}>
        {PURPOSES.map((value) => {
          const selected = purpose === value;
          return (
            <Pressable
              key={value}
              accessibilityRole="radio"
              accessibilityState={{ checked: selected }}
              accessibilityLabel={t(PURPOSE_LABEL[value])}
              onPress={() => choose(value)}
              style={{
                minHeight: minTouchTarget,
                justifyContent: 'center',
                paddingHorizontal: spacing[4],
                paddingVertical: spacing[2],
                borderRadius: radii.xl,
                borderWidth: 1,
                borderColor: selected ? colors.primary : colors.border,
                backgroundColor: selected ? colors.accent : colors.card,
              }}>
              <Text variant="label" style={{ color: selected ? colors.accentForeground : colors.foreground }}>
                {t(PURPOSE_LABEL[value])}
              </Text>
            </Pressable>
          );
        })}
      </View>
      {send.isError ? (
        <ProblemBanner
          error={send.error}
          fallbackTitle={t('mobile.reportcards.request.failedTitle')}
          fallbackBody={t('mobile.reportcards.request.failedBody')}
        />
      ) : null}
      <Button label={t('mobile.reportcards.request.send')} disabled={!purpose} loading={send.isPending} onPress={() => void submit()} />
      <Button variant="ghost" label={t('common.cancel')} onPress={onClose} />
    </Sheet>
  );
}
