import { getTranslations } from "next-intl/server";
import { Suspense } from "react";
import { LoadingRows } from "@/components/console/states";
import { SchoolNumbersView } from "@/components/school/school-numbers";

export async function generateMetadata() {
  const t = await getTranslations("school.numbers");
  return { title: t("title") };
}

export default function SchoolNumbersPage() {
  // The week range lives in the query string (ISO week codes), which is read on the client inside this boundary.
  return (
    <Suspense fallback={<LoadingRows />}>
      <SchoolNumbersView />
    </Suspense>
  );
}
