import { getTranslations } from "next-intl/server";
import { UsersView } from "@/components/console/users-view";

export async function generateMetadata() {
  const t = await getTranslations("console.nav");
  // The title never carries what was searched for.
  return { title: t("users") };
}

export default function UsersPage() {
  return <UsersView />;
}
