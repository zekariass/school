/**
 * The group-class payment this app started last: two ids (the payment and its enrolment), in memory only, for the way back from the
 * provider's page (`/fees/returned` lands on the status of the payment this phone started last, by its kind: `lib/fees/last-started.ts`).
 * Never an amount, a name, a reference or a link; dropped at sign-out and when the session ends.
 */
import { clearStartedKind, noteStartedKind } from '@/lib/fees/last-started';
import { isUuid } from '@/lib/fees/model';

export interface GroupPayment {
  paymentId: string;
  enrolmentId: string;
}

let last: GroupPayment | null = null;

/** Remembers the payment just started. Anything that is not two ids is refused. */
export function rememberGroupPayment(next: { paymentId: string; enrolmentId: string }): void {
  if (!isUuid(next.paymentId) || !isUuid(next.enrolmentId)) return;
  last = { paymentId: next.paymentId, enrolmentId: next.enrolmentId };
  noteStartedKind('group');
}

export const getLastGroupPayment = (): GroupPayment | null => last;

/** Sign-out and end of the session. */
export function clearGroupPayments(): void {
  last = null;
  clearStartedKind();
}
