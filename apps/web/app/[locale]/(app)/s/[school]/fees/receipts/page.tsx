import { Suspense } from "react";
import { ReceiptsView } from "@/components/fees/receipts-view";
import { Skeleton } from "@/components/ui/skeleton";

/** The school's receipts. A student in the address (an id) is read inside Suspense. */
export default function ReceiptsPage() {
  return (
    <Suspense fallback={<Skeleton className="h-64 rounded-2xl" />}>
      <ReceiptsView />
    </Suspense>
  );
}
