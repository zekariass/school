import { notFound } from "next/navigation";
import { getTranslations } from "next-intl/server";
import { TutorSectionDetail } from "@/components/groups/tutor-section-detail";
import { TutorShell } from "@/components/tutors/tutor-shell";
import { isUuid } from "@/lib/feed/ids";

export async function generateMetadata() {
  const t = await getTranslations("groupClasses.tutor.section");
  // The document title is fixed: it never carries a class's title or a learner's name.
  return { title: t("pageTitle") };
}

/** One weekly time of a class as its tutor sees it. `sectionId` is runtime data, read inside Suspense (the shell has one), and the only thing in the address. */
export default function TutorGroupSectionPage({ params }: PageProps<"/[locale]/tutor/group-sections/[sectionId]">) {
  return (
    <TutorShell>
      <Section params={params} />
    </TutorShell>
  );
}

async function Section({ params }: { params: PageProps<"/[locale]/tutor/group-sections/[sectionId]">["params"] }) {
  const { sectionId } = await params;
  if (!isUuid(sectionId)) notFound();
  return <TutorSectionDetail sectionId={sectionId} />;
}
