import { Suspense } from "react";
import { AppHeader } from "@/components/app-header";
import { SiteHeader } from "@/components/site-header";
import { Skeleton } from "@/components/ui/skeleton";
import { requireSession } from "@/lib/server/dal";

/**
 * The frame of a family page of the tutors area: the signed-in bar and the page's main. It reads the session inside `<Suspense>`
 * (cacheComponents), and the page's own gate (the API's capabilities) decides inside `children` whether anything is drawn.
 * The document title of these pages is a fixed sentence: it never carries a name or a search.
 */
export function TutoringPage({ children }: { children: React.ReactNode }) {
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
      <AppHeader me={me} />
      <main id="main" className="mx-auto flex w-full max-w-6xl flex-1 flex-col gap-6 px-3 md:px-8 py-8">
        <Suspense fallback={<Skeleton className="h-96 rounded-2xl" />}>{children}</Suspense>
      </main>
    </>
  );
}
