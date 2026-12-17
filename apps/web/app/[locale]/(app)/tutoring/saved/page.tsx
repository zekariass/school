import { getTranslations } from "next-intl/server";
import { SavedView } from "@/components/tutoring/saved-view";
import { TutoringPage } from "@/components/tutoring/tutoring-page";

export async function generateMetadata() {
  const t = await getTranslations("tutoring.saved");
  // The document title never carries a tutor's name.
  return { title: t("title") };
}

/** The tutors this adult saved. The API decides who may use it. */
export default function SavedTutorsPage() {
  return (
    <TutoringPage>
      <SavedView />
    </TutoringPage>
  );
}
