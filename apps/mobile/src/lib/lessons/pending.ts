/**
 * The lesson payment this app started last: two ids (the payment and its booking) and the moment, in memory only, for the way back
 * from the provider's page (`/fees/returned` lands on the status of the newest payment this phone started, a lesson's or an
 * invoice's). Never an amount, a name, a reference or a link; dropped at sign-out and when the session ends.
 */
import { isUuid } from '@/lib/fees/model';

export interface LessonPayment {
  paymentId: string;
  bookingId: string;
  at: number;
}

let last: LessonPayment | null = null;

/** Remembers the payment just started. Anything that is not two ids is refused. */
export function rememberLessonPayment(next: { paymentId: string; bookingId: string }, now: number = Date.now()): void {
  if (!isUuid(next.paymentId) || !isUuid(next.bookingId)) return;
  last = { paymentId: next.paymentId, bookingId: next.bookingId, at: now };
}

export const getLastLessonPayment = (): LessonPayment | null => last;

/** Sign-out and end of the session. */
export function clearLessonPayments(): void {
  last = null;
}
