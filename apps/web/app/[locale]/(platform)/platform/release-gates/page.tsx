import { getTranslations } from "next-intl/server";
import { Suspense } from "react";
import { ReleaseGatesView } from "@/components/console/release-gates-view";
import { LoadingRows } from "@/components/console/states";

export async function generateMetadata() {
  const t = await getTranslations("console.nav");
  return { title: t("releaseGates") };
}

export default function ReleaseGatesPage() {
  // The week range and the school live in the query string (ISO weeks and an id), which is read on the client inside this boundary.
  return (
    <Suspense fallback={<LoadingRows />}>
      <ReleaseGatesView />
    </Suspense>
  );
}
