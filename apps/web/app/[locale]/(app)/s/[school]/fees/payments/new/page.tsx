import { Suspense } from "react";
import { RecordPayment } from "@/components/fees/record-payment";
import { Skeleton } from "@/components/ui/skeleton";

/** The cashier's desk. The student and invoice in the address are ids only, read inside Suspense (cacheComponents). */
export default function RecordPaymentPage() {
  return (
    <Suspense fallback={<Skeleton className="h-96 rounded-2xl" />}>
      <RecordPayment />
    </Suspense>
  );
}
