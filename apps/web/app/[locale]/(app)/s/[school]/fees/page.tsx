import { Suspense } from "react";
import { InvoicesView } from "@/components/fees/invoices-view";
import { Skeleton } from "@/components/ui/skeleton";

/** The school's invoices. The filter by run comes from the address (an id only), so the view reads it inside Suspense. */
export default function FeesPage() {
  return (
    <Suspense fallback={<Skeleton className="h-64 rounded-2xl" />}>
      <InvoicesView />
    </Suspense>
  );
}
