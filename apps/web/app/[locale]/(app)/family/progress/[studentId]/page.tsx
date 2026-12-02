import { notFound } from "next/navigation";
import { getTranslations } from "next-intl/server";
import { Suspense } from "react";
import { FamilyProgress } from "@/components/curriculum/family-progress";
import { FamilyShell } from "@/components/family/family-shell";
import { Skeleton } from "@/components/ui/skeleton";
import { isUuid } from "@/lib/feed/ids";

export async function generateMetadata() {
  const t = await getTranslations("family.progress");
  return { title: t("title") };
}

/** One child's progress. `studentId` is runtime data, so it is read inside Suspense (cacheComponents). */
export default function ChildProgressPage({ params }: PageProps<"/[locale]/family/progress/[studentId]">) {
  return (
    <FamilyShell>
      <Suspense fallback={<Skeleton className="h-64 rounded-2xl" />}>
        <Child params={params} />
      </Suspense>
    </FamilyShell>
  );
}

async function Child({ params }: { params: PageProps<"/[locale]/family/progress/[studentId]">["params"] }) {
  const { studentId } = await params;
  if (!isUuid(studentId)) notFound();
  return <FamilyProgress initialStudentId={studentId} />;
}
