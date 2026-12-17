import { getTranslations } from "next-intl/server";
import { GroupClassesView } from "@/components/tutoring/group-classes-view";
import { TutoringPage } from "@/components/tutoring/tutoring-page";

export async function generateMetadata() {
  const t = await getTranslations("tutoring.groups");
  // The document title is fixed: it never carries a search.
  return { title: t("title") };
}

/** "Group classes": the page shell; the classes arrive with a later milestone. */
export default function GroupClassesPage() {
  return (
    <TutoringPage>
      <GroupClassesView />
    </TutoringPage>
  );
}
