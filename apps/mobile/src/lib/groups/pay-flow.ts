import type { Payable } from '@/lib/fees/checkout';
import type { PayDeps } from '@/lib/fees/pay-flow';
import { runPayableFlow, type LessonPayResult } from '@/lib/lessons/pay-flow';

import { rememberGroupPayment } from './pending';

/**
 * Paying a held group-class place: the same hand-off as the school fees and the lessons (`lib/lessons/pay-flow.ts`
 * `runPayableFlow`, over the fees' `stepAfterStart`), for the payable type GROUP_ENROLMENT. The server starts the payment (no amount,
 * currency or provider is sent), the checkout link is opened once in the in-app browser and never kept, and whatever happens here
 * the status screen asks the server what became of it: nothing in this file ever says that anything was paid. The `Idempotency-Key`
 * of the start is the fees' one (`pay-key.ts`): one key per payable, kept only while whether the request was carried out is not known.
 */
export type GroupPayResult = LessonPayResult;

export const groupPayable = (enrolmentId: string): Payable => ({ payableType: 'GROUP_ENROLMENT', payableId: enrolmentId });

export const runGroupPayment = (enrolmentId: string, deps: PayDeps): Promise<GroupPayResult> =>
  runPayableFlow(groupPayable(enrolmentId), (paymentId) => rememberGroupPayment({ paymentId, enrolmentId }), deps);
