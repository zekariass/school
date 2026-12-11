import { getTranslations } from "next-intl/server";
import { OpsRefundsView } from "@/components/console/lessons-refunds-view";

export async function generateMetadata() {
  const t = await getTranslations("console.nav");
  // The title never carries an id, an amount or a reference.
  return { title: t("tutoringRefunds") };
}

export default function OpsRefundsPage() {
  return <OpsRefundsView />;
}
