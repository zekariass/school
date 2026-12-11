import { getTranslations } from "next-intl/server";
import { EnrolmentsView } from "@/components/groups/enrolments-view";
import { TutoringPage } from "@/components/tutoring/tutoring-page";

export async function generateMetadata() {
  const t = await getTranslations("groupClasses.list");
  // The document title never carries a class, a tutor or a child's name.
  return { title: t("title") };
}

/** The family's group classes (the third page of "My lessons"). The API decides who may use it. */
export default function GroupEnrolmentsPage() {
  return (
    <TutoringPage>
      <EnrolmentsView />
    </TutoringPage>
  );
}
