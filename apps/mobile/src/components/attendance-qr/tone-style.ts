import type { SemanticColors } from '@school/design-tokens';

import type { FeedbackKind } from '@/lib/points/feedback-plan';
import type { Tone } from '@/lib/attendance-qr/results';

/**
 * How a result looks and feels: a symbol (never colour alone), an accent from the design tokens, and which of the
 * existing feedback helpers (`lib/points/feedback.ts`: haptic + the app's own short sounds) it plays.
 */
export interface ToneStyle {
  readonly symbol: { ios: string; android: string };
  readonly accent: (colors: SemanticColors) => string;
  readonly feedback: FeedbackKind;
}

export const TONE_STYLE: Readonly<Record<Tone, ToneStyle>> = {
  success: { symbol: { ios: 'checkmark.circle.fill', android: 'check_circle' }, accent: (c) => c.success, feedback: 'award' },
  late: { symbol: { ios: 'clock.fill', android: 'schedule' }, accent: (c) => c.warning, feedback: 'award' },
  info: { symbol: { ios: 'info.circle.fill', android: 'info' }, accent: (c) => c.info, feedback: 'pick' },
  warning: { symbol: { ios: 'exclamationmark.triangle.fill', android: 'warning' }, accent: (c) => c.warning, feedback: 'needsWork' },
  error: { symbol: { ios: 'xmark.circle.fill', android: 'cancel' }, accent: (c) => c.destructive, feedback: 'needsWork' },
};
