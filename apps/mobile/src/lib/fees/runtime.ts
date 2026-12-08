import type { QueryClient } from '@tanstack/react-query';

import { queryClient } from '@/lib/query/query-client';

import { clearAsked } from './asked';
import { FEES_ROOT } from './keys';
import { clearPayKeys } from './pay-key';
import { clearPendingPayments } from './pending';
import { clearReceiptWatch } from './receipt-watch';
import { endFeesEpoch } from './session-epoch';

/**
 * Sign-out and end of the session: every cached page of the fees, the remembered payment, the pay keys and the markers go, and
 * a payment still being started is told to touch nothing.
 */
export function clearFeesMemory(client: QueryClient = queryClient): void {
  endFeesEpoch();
  clearPendingPayments();
  clearPayKeys();
  clearReceiptWatch();
  clearAsked();
  client.removeQueries({ queryKey: [FEES_ROOT] });
}
