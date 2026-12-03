import { Suspense } from "react";
import { PaymentsView } from "@/components/fees/payments-view";
import { Skeleton } from "@/components/ui/skeleton";

/** Recorded cash, cheques and slips: the verification queue. A student in the address (an id) is read inside Suspense. */
export default function PaymentsPage() {
  return (
    <Suspense fallback={<Skeleton className="h-64 rounded-2xl" />}>
      <PaymentsView />
    </Suspense>
  );
}
