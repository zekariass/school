import { notFound } from "next/navigation";
import { getTranslations } from "next-intl/server";
import { Suspense } from "react";
import { FamilyWork } from "@/components/assignments/family-work";
import { FamilyShell } from "@/components/family/family-shell";
import { Skeleton } from "@/components/ui/skeleton";
import { isUuid } from "@/lib/feed/ids";

export async function generateMetadata() {
  const t = await getTranslations("family.assignments");
  return { title: t("title") };
}

/** One child's work. `studentId` is runtime data, so it is read inside Suspense (cacheComponents). */
export default function ChildAssignmentsPage({ params }: PageProps<"/[locale]/family/assignments/[studentId]">) {
  return (
    <FamilyShell>
      <Suspense fallback={<Skeleton className="h-64 rounded-2xl" />}>
        <Child params={params} />
      </Suspense>
    </FamilyShell>
  );
}

async function Child({ params }: { params: PageProps<"/[locale]/family/assignments/[studentId]">["params"] }) {
  const { studentId } = await params;
  if (!isUuid(studentId)) notFound();
  return <FamilyWork initialStudentId={studentId} />;
}
