import { Suspense } from "react";
import { SiteHeader } from "@/components/site-header";
import { Skeleton } from "@/components/ui/skeleton";
import { requireSession } from "@/lib/server/dal";

/**
 * The frame of the tutor's own pages below `/tutor` (the invoices and receipts): the signed-in bar and one column, the same as
 * the tutor area itself. The session is read inside Suspense (`cacheComponents`). What the API allows is decided by its answers.
 */
export function TutorShell({ children }: { children: React.ReactNode }) {
  return (
    <Suspense fallback={<SiteHeader />}>
      <Frame>{children}</Frame>
    </Suspense>
  );
}

async function Frame({ children }: { children: React.ReactNode }) {
  const me = await requireSession();
  return (
    <>
      <SiteHeader user={{ name: me.displayName }} />
      <main id="main" className="mx-auto flex w-full max-w-4xl flex-1 flex-col gap-6 px-3 md:px-8 py-8 print:max-w-none print:p-0">
        <Suspense fallback={<Skeleton className="h-96 rounded-2xl" />}>{children}</Suspense>
      </main>
    </>
  );
}
