import { Suspense } from "react";
import { CreditListView } from "@/components/fees/credit-list";
import { Skeleton } from "@/components/ui/skeleton";

/** Uses and returns of credit: the approval queue. A student in the address (an id) is read inside Suspense. */
export default function CreditPage() {
  return (
    <Suspense fallback={<Skeleton className="h-64 rounded-2xl" />}>
      <CreditListView />
    </Suspense>
  );
}
