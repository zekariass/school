"use client";

import { useTranslations } from "next-intl";
import { useCan } from "@/components/console/console-context";
import { SECTION_ICONS } from "@/components/console/section-icons";
import { NothingHere } from "@/components/moderation/nothing-here";
import { PageHeader, pageContainerClass } from "@/components/school/page-header";
import { P } from "@/lib/console/permissions";
import { DownloadsPanel } from "./downloads-panel";

/** `/platform/downloads` (U-34): the platform reports that are prepared in the background, for the staff who hold their permission. */
export function PlatformDownloadsView() {
  const t = useTranslations("reports");
  const can = useCan(P.paymentsRead);
  if (!can) return <NothingHere homeHref="/platform" />;
  return (
    <div className={pageContainerClass("narrow")}>
      <PageHeader icon={SECTION_ICONS.downloads} title={t("title")} description={t("platformSubtitle")} />
      <DownloadsPanel scope={{ kind: "platform" }} />
    </div>
  );
}
