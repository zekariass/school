import { getTranslations } from "next-intl/server";
import { IdCardPrint } from "@/components/idcards/id-card-print";

export async function generateMetadata() {
  const t = await getTranslations("school.idcards.print");
  return { title: t("title") };
}

export default function IdCardsPrintPage() {
  return <IdCardPrint />;
}
