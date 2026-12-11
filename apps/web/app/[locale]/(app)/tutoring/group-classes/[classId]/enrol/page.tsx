import { getTranslations } from "next-intl/server";
import { EnrolView } from "@/components/groups/enrol-view";
import { TutoringPage } from "@/components/tutoring/tutoring-page";
import { parseEnrolLink } from "@/lib/groups/rules";

export async function generateMetadata() {
  const t = await getTranslations("groupClasses.enrol");
  // The document title never carries a class's title, a tutor's or a child's name.
  return { title: t("pageTitle") };
}

type EnrolPageProps = PageProps<"/[locale]/tutoring/group-classes/[classId]/enrol">;

/**
 * The confirm page of an enrolment. The address holds the class's id and the chosen weekly time's id (read inside Suspense, as
 * runtime data) and never a name; anything else in it is no enrolment at all.
 */
export default function EnrolPage({ params, searchParams }: EnrolPageProps) {
  return (
    <TutoringPage>
      <Confirm params={params} searchParams={searchParams} />
    </TutoringPage>
  );
}

async function Confirm({ params, searchParams }: { params: EnrolPageProps["params"]; searchParams: EnrolPageProps["searchParams"] }) {
  const [{ classId }, query] = await Promise.all([params, searchParams]);
  const one = (value: string | string[] | undefined) => (typeof value === "string" ? value : undefined);
  return <EnrolView link={parseEnrolLink({ classId, section: one(query.section) })} />;
}
