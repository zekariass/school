import { notFound } from "next/navigation";
import { Suspense } from "react";
import { StatementView } from "@/components/fees/statement-view";
import { Skeleton } from "@/components/ui/skeleton";
import { isUuid } from "@/lib/feed/ids";

export default function StatementPage({ params }: PageProps<"/[locale]/s/[school]/fees/students/[studentId]">) {
  return (
    <Suspense fallback={<Skeleton className="h-96 rounded-2xl" />}>
      <Statement params={params} />
    </Suspense>
  );
}

async function Statement({ params }: { params: PageProps<"/[locale]/s/[school]/fees/students/[studentId]">["params"] }) {
  const { studentId } = await params;
  if (!isUuid(studentId)) notFound();
  return <StatementView studentId={studentId} />;
}
