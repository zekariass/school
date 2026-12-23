import type { ReactNode } from 'react';
import { View } from 'react-native';
import { useTranslations } from 'use-intl';

import { useAnnounce } from '@/lib/a11y/use-announce';
import { payoutProblemKind } from '@/lib/payouts/problem';
import type { Tone } from '@/lib/payouts/rules';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { SectionLabel, Tag, Text } from '../ui';

/** The words of a refusal: the API's own sentence, "no connection", or the screen's fixed one; a 429 adds the wait it asked for. */
export function usePayoutProblemText(): (error: unknown, fallback: string) => string {
  const t = useTranslations();
  return (error, fallback) => {
    const kind = payoutProblemKind(error);
    if (kind.kind === 'detail') return kind.waitSeconds ? `${kind.detail} ${t('mobile.payouts.problem.wait', { seconds: kind.waitSeconds })}` : kind.detail;
    return kind.kind === 'noConnection' ? t('mobile.network.noConnection') : fallback;
  };
}

/** A refusal shown beside the control that caused it, announced to a screen reader. */
export function PayoutProblem({ error, fallback }: { error: unknown; fallback: string }) {
  const text = usePayoutProblemText()(error, fallback);
  useAnnounce(text);
  return (
    <Text variant="caption" tone="destructive" accessibilityRole="alert" accessibilityLiveRegion="polite">
      {text}
    </Text>
  );
}

/** A small pill: the word carries the meaning, the colour (by tone) only helps. */
export function Chip({ label, tone }: { label: string; tone: Tone }) {
  return (
    <View style={{ alignSelf: 'flex-start' }}>
      <Tag tone={tone === 'good' ? 'success' : tone === 'bad' ? 'danger' : 'neutral'} label={label} />
    </View>
  );
}

/** A section of the wallet: a heading, one sentence, then the content. */
export function Section({ title, hint, children }: { title: string; hint?: string | undefined; children: ReactNode }) {
  const { spacing } = useAppTheme();
  return (
    <View style={{ gap: spacing[3] }}>
      <View style={{ gap: spacing[1] }}>
        <SectionLabel label={title} />
        {hint ? <Text variant="callout" tone="muted">{hint}</Text> : null}
      </View>
      {children}
    </View>
  );
}
