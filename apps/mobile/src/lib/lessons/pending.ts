/**
 * The lesson payment this app started last: two ids (the payment and its booking), in memory only, for the way back from the
 * provider's page (`/fees/returned` lands on the status of the payment this phone started last, by its kind: `lib/fees/last-started.ts`). Never an amount, a name, a reference or a link; dropped at sign-out and when the session ends.
 */
import { clearStartedKind, noteStartedKind } from '@/lib/fees/last-started';
import { isUuid } from '@/lib/fees/model';

export interface LessonPayment {
  paymentId: string;
  bookingId: string;
}

let last: LessonPayment | null = null;

/** Remembers the payment just started. Anything that is not two ids is refused. */
export function rememberLessonPayment(next: { paymentId: string; bookingId: string }): void {
  if (!isUuid(next.paymentId) || !isUuid(next.bookingId)) return;
  last = { paymentId: next.paymentId, bookingId: next.bookingId };
  noteStartedKind('lesson');
}

export const getLastLessonPayment = (): LessonPayment | null => last;

/** Sign-out and end of the session. */
export function clearLessonPayments(): void {
  last = null;
  clearStartedKind();
}
