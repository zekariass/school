import { getTranslations } from "next-intl/server";
import { Suspense } from "react";
import { AuditView } from "@/components/console/audit-view";
import { LoadingRows } from "@/components/console/states";

export async function generateMetadata() {
  const t = await getTranslations("console.nav");
  return { title: t("audit") };
}

export default function AuditLogPage() {
  // The filters live in the query string, which is read on the client inside this boundary.
  return (
    <Suspense fallback={<LoadingRows />}>
      <AuditView />
    </Suspense>
  );
}
