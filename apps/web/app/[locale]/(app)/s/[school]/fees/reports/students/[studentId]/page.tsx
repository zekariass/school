import { notFound } from "next/navigation";
import { Suspense } from "react";
import { StatementReportView } from "@/components/fees/report-statement";
import { Skeleton } from "@/components/ui/skeleton";
import { isUuid } from "@/lib/feed/ids";

export default function StatementReportPage({ params }: PageProps<"/[locale]/s/[school]/fees/reports/students/[studentId]">) {
  return (
    <Suspense fallback={<Skeleton className="h-96 rounded-2xl" />}>
      <Statement params={params} />
    </Suspense>
  );
}

async function Statement({ params }: { params: PageProps<"/[locale]/s/[school]/fees/reports/students/[studentId]">["params"] }) {
  const { studentId } = await params;
  if (!isUuid(studentId)) notFound();
  return <StatementReportView studentId={studentId} />;
}
