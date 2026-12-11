import { getTranslations } from "next-intl/server";
import { OpsGroupSectionsView } from "@/components/console/groups-sections-view";

export async function generateMetadata() {
  const t = await getTranslations("console.nav");
  // The title never carries an id, a status or an amount.
  return { title: t("tutoringGroups") };
}

export default function OpsGroupSectionsPage() {
  return <OpsGroupSectionsView />;
}
