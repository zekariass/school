"use client";

import { LibraryBigIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { EmptyNotice } from "@/components/console/states";

/** What the library pages show while the school has not switched the library on (the API answered 403 `library.feature_disabled`). */
export function FeatureOffNotice() {
  const t = useTranslations("school.library");
  return (
    <div data-testid="library-off">
      <EmptyNotice icon={LibraryBigIcon}>{t("featureOff")}</EmptyNotice>
    </div>
  );
}
