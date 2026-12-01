import { getTranslations } from "next-intl/server";
import { SupportSessionsView } from "@/components/console/support-sessions-view";

export async function generateMetadata() {
  const t = await getTranslations("console.nav");
  return { title: t("support") };
}

export default function SupportPage() {
  return <SupportSessionsView />;
}
