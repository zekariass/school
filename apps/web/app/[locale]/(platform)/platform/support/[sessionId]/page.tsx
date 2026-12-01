import { notFound } from "next/navigation";
import { getTranslations } from "next-intl/server";
import { Suspense } from "react";
import { SupportSessionView } from "@/components/console/support-session-view";
import { Skeleton } from "@/components/ui/skeleton";
import { isUuid } from "@/lib/feed/ids";

export async function generateMetadata() {
  const t = await getTranslations("console.nav");
  // The document title never carries anything about the account that is being looked at.
  return { title: t("support") };
}

/** `sessionId` is runtime data, read inside Suspense. */
export default function SupportSessionPage({ params }: PageProps<"/[locale]/platform/support/[sessionId]">) {
  return (
    <Suspense fallback={<Skeleton className="h-96 rounded-2xl" />}>
      <Detail params={params} />
    </Suspense>
  );
}

async function Detail({ params }: { params: PageProps<"/[locale]/platform/support/[sessionId]">["params"] }) {
  const { sessionId } = await params;
  if (!isUuid(sessionId)) notFound();
  return <SupportSessionView sessionId={sessionId} />;
}
