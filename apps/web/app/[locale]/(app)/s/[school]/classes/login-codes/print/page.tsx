import { getTranslations } from "next-intl/server";
import { BulkPrintView } from "@/components/school/print-sheet";

export async function generateMetadata() {
  const t = await getTranslations("school.print");
  return { title: t("title") };
}

/** The sign-in code sheets of several classes at once; the codes live only in the workspace's memory (`IssuedCodesProvider`). */
export default function BulkPrintPage() {
  return <BulkPrintView />;
}
