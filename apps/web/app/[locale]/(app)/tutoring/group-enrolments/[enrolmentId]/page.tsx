import { notFound } from "next/navigation";
import { getTranslations } from "next-intl/server";
import { EnrolmentDetail } from "@/components/groups/enrolment-detail";
import { TutoringPage } from "@/components/tutoring/tutoring-page";
import { isUuid } from "@/lib/feed/ids";

export async function generateMetadata() {
  const t = await getTranslations("groupClasses.enrolment");
  // The document title is fixed: it never carries a class, a tutor's or a child's name.
  return { title: t("pageTitle") };
}

/** One enrolment of the family (its pay step, sessions and actions). `enrolmentId` is runtime data, read inside Suspense, and the only thing in the address. */
export default function EnrolmentPage({ params }: PageProps<"/[locale]/tutoring/group-enrolments/[enrolmentId]">) {
  return (
    <TutoringPage>
      <Enrolment params={params} />
    </TutoringPage>
  );
}

async function Enrolment({ params }: { params: PageProps<"/[locale]/tutoring/group-enrolments/[enrolmentId]">["params"] }) {
  const { enrolmentId } = await params;
  if (!isUuid(enrolmentId)) notFound();
  return <EnrolmentDetail enrolmentId={enrolmentId} />;
}
