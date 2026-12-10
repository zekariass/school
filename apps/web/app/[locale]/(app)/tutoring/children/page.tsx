import { getTranslations } from "next-intl/server";
import { LearnersView } from "@/components/tutoring/learners-view";
import { TutoringPage } from "@/components/tutoring/tutoring-page";

export async function generateMetadata() {
  const t = await getTranslations("tutoring.learners");
  // The document title never carries a child's name.
  return { title: t("title") };
}

/** "My children": the learners of this adult for tutoring. The API decides who may use it. */
export default function LearnersPage() {
  return (
    <TutoringPage>
      <LearnersView />
    </TutoringPage>
  );
}
