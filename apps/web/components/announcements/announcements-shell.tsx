import { Suspense } from "react";
import { AppHeader } from "@/components/app-header";
import { SiteHeader } from "@/components/site-header";
import { Skeleton } from "@/components/ui/skeleton";
import { requireSession, type Me } from "@/lib/server/dal";

/**
 * Header and a centered column for the announcement inbox and for an announcement opened from a notification.
 * Reads the session inside Suspense (cacheComponents) and hands it to `children`, a function of the signed-in user.
 */
export function AnnouncementsShell({ children }: { children: (me: Me) => React.ReactNode }) {
  return (
    <Suspense fallback={<SiteHeader />}>
      <Shell>{children}</Shell>
    </Suspense>
  );
}

async function Shell({ children }: { children: (me: Me) => React.ReactNode }) {
  const me = await requireSession();
  return (
    <>
      <AppHeader me={me} />
      <main id="main" className="mx-auto flex w-full max-w-3xl flex-1 flex-col gap-6 px-3 md:px-8 py-6">
        <Suspense fallback={<Skeleton className="h-64 rounded-2xl" />}>{children(me)}</Suspense>
      </main>
    </>
  );
}
