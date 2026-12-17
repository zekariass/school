import { notFound } from "next/navigation";
import { getTranslations } from "next-intl/server";
import { ClassDetailView } from "@/components/groups/class-detail-view";
import { TutoringPage } from "@/components/tutoring/tutoring-page";
import { isUuid } from "@/lib/feed/ids";

export async function generateMetadata() {
  const t = await getTranslations("groupClasses.detail");
  // The document title is fixed: it never carries the class's title, a tutor's name or a search.
  return { title: t("pageTitle") };
}

/** One group class. `classId` is runtime data, read inside Suspense, and the only thing in the address. */
export default function GroupClassPage({ params }: PageProps<"/[locale]/tutoring/group-classes/[classId]">) {
  return (
    <TutoringPage>
      <Detail params={params} />
    </TutoringPage>
  );
}

async function Detail({ params }: { params: PageProps<"/[locale]/tutoring/group-classes/[classId]">["params"] }) {
  const { classId } = await params;
  if (!isUuid(classId)) notFound();
  return <ClassDetailView classId={classId} />;
}
