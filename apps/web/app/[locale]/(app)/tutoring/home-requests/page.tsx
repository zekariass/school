import { getTranslations } from "next-intl/server";
import { FamilyRequestsView } from "@/components/home/family-requests-view";
import { TutoringPage } from "@/components/tutoring/tutoring-page";

export async function generateMetadata() {
  const t = await getTranslations("home.list");
  // The document title never carries a tutor's or a child's name.
  return { title: t("title") };
}

/** "My home requests": the family's requests to tutors who come to the learner's home. The API decides who may use it. */
export default function HomeRequestsPage() {
  return (
    <TutoringPage>
      <FamilyRequestsView />
    </TutoringPage>
  );
}
