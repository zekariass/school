"use client";

import { openPayout } from "@/lib/payouts/rules";
import { AccountsCard } from "./accounts-card";
import { RequestCard } from "./request-card";
import { RequestsCard, usePayoutRequests } from "./requests-card";

/**
 * The payout part of the tutor's wallet (M49w): ask for a payout, follow the requests, keep the accounts the money goes to. A
 * payout is a transfer that platform finance makes and records, so the screens say where a request is and never claim money has
 * arrived before the API says PAID. Everything shown is what the API sent; the only checks here save a round trip.
 */
export function PayoutsPanel() {
  const requests = usePayoutRequests();
  const open = openPayout(requests.data?.pages.flatMap((page) => page.items) ?? []);
  return (
    <div className="flex flex-col gap-6" data-testid="payouts-panel">
      <RequestCard open={open} />
      <RequestsCard query={requests} />
      <AccountsCard />
    </div>
  );
}
