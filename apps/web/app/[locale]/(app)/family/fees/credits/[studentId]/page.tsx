import { notFound } from "next/navigation";
import { getTranslations } from "next-intl/server";
import { Suspense } from "react";
import { FamilyShell } from "@/components/family/family-shell";
import { FamilyCredits } from "@/components/fees/family-credit";
import { Skeleton } from "@/components/ui/skeleton";
import { isUuid } from "@/lib/feed/ids";

export async function generateMetadata() {
  const t = await getTranslations("family.fees.credit");
  return { title: t("title") };
}

/** One child's credit (where the notices about it lead). `studentId` is runtime data, so it is read inside Suspense. */
export default function ChildCreditPage({ params }: PageProps<"/[locale]/family/fees/credits/[studentId]">) {
  return (
    <FamilyShell>
      <Suspense fallback={<Skeleton className="h-96 rounded-2xl" />}>
        <Credit params={params} />
      </Suspense>
    </FamilyShell>
  );
}

async function Credit({ params }: { params: PageProps<"/[locale]/family/fees/credits/[studentId]">["params"] }) {
  const { studentId } = await params;
  if (!isUuid(studentId)) notFound();
  return <FamilyCredits studentId={studentId} />;
}
