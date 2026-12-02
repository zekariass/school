import { notFound } from "next/navigation";
import { Suspense } from "react";
import { RunDetail } from "@/components/fees/run-detail";
import { Skeleton } from "@/components/ui/skeleton";
import { isUuid } from "@/lib/feed/ids";

export default function RunPage({ params }: PageProps<"/[locale]/s/[school]/fees/runs/[runId]">) {
  return (
    <Suspense fallback={<Skeleton className="h-96 rounded-2xl" />}>
      <Run params={params} />
    </Suspense>
  );
}

async function Run({ params }: { params: PageProps<"/[locale]/s/[school]/fees/runs/[runId]">["params"] }) {
  const { runId } = await params;
  if (!isUuid(runId)) notFound();
  return <RunDetail runId={runId} />;
}
