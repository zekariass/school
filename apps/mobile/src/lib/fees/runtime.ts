import type { QueryClient } from '@tanstack/react-query';

import { queryClient } from '@/lib/query/query-client';

import { FEES_ROOT } from './keys';
import { clearPayKeys } from './pay-key';
import { forgetPendingPayment } from './pending';

/** Sign-out and end of the session: every cached page of the fees, the remembered payment and the pay keys go. */
export function clearFeesMemory(client: QueryClient = queryClient): void {
  forgetPendingPayment();
  clearPayKeys();
  client.removeQueries({ queryKey: [FEES_ROOT] });
}
