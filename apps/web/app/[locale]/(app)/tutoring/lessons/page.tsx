import { getTranslations } from "next-intl/server";
import { MyLessonsView } from "@/components/lessons/my-lessons-view";
import { TutoringPage } from "@/components/tutoring/tutoring-page";

export async function generateMetadata() {
  const t = await getTranslations("lessons.list");
  // The document title never carries a tutor's or a child's name.
  return { title: t("title") };
}

/** "My lessons": the family's upcoming and past lessons. The API decides who may use it. */
export default function MyLessonsPage() {
  return (
    <TutoringPage>
      <MyLessonsView />
    </TutoringPage>
  );
}
