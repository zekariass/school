import { notFound } from "next/navigation";
import { getTranslations } from "next-intl/server";
import { Suspense } from "react";
import { PlanDetail } from "@/components/lesson-plans/plan-detail";
import { Skeleton } from "@/components/ui/skeleton";
import { isUuid } from "@/lib/feed/ids";

export async function generateMetadata() {
  const t = await getTranslations("nav");
  return { title: t("lessonPlans") };
}

export default function LessonPlanPage({ params }: PageProps<"/[locale]/s/[school]/lesson-plans/[planId]">) {
  // `planId` is runtime data: read inside Suspense (cacheComponents).
  return (
    <Suspense fallback={<Skeleton className="h-96 rounded-2xl" />}>
      <Plan params={params} />
    </Suspense>
  );
}

async function Plan({ params }: { params: PageProps<"/[locale]/s/[school]/lesson-plans/[planId]">["params"] }) {
  const { planId } = await params;
  if (!isUuid(planId)) notFound();
  return <PlanDetail planId={planId} />;
}
