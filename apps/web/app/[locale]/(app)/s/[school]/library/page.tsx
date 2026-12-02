import { getTranslations } from "next-intl/server";
import { LibraryView } from "@/components/library/library-view";

/** The title is the fixed word "Library": a resource's title, a search or a filter never reaches it. */
export async function generateMetadata() {
  const t = await getTranslations("nav");
  return { title: t("library") };
}

export default function LibraryPage() {
  return <LibraryView />;
}
