import { notFound } from "next/navigation";
import { getTranslations } from "next-intl/server";
import { Suspense } from "react";
import { FamilyExams } from "@/components/exams/family/family-exams";
import { FamilyShell } from "@/components/family/family-shell";
import { Skeleton } from "@/components/ui/skeleton";
import { isUuid } from "@/lib/feed/ids";

export async function generateMetadata() {
  const t = await getTranslations("family.exams.guardian");
  return { title: t("title") };
}

/** One child's exams. `studentId` is runtime data, so it is read inside Suspense (cacheComponents). */
export default function ChildExamsPage({ params }: PageProps<"/[locale]/family/exams/[studentId]">) {
  return (
    <FamilyShell>
      <Suspense fallback={<Skeleton className="h-64 rounded-2xl" />}>
        <Child params={params} />
      </Suspense>
    </FamilyShell>
  );
}

async function Child({ params }: { params: PageProps<"/[locale]/family/exams/[studentId]">["params"] }) {
  const { studentId } = await params;
  if (!isUuid(studentId)) notFound();
  return <FamilyExams initialStudentId={studentId} />;
}
