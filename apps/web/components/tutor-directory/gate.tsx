"use client";

import { useQuery } from "@tanstack/react-query";
import { SearchIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { EmptyNotice, ErrorNotice, LoadingRows } from "@/components/console/states";
import { NothingHere } from "@/components/moderation/nothing-here";
import { PageHeader } from "@/components/school/page-header";
import { errorMessage } from "@/lib/console/errors";
import { DIRECTORY_GC_MS, REFERENCE_STALE_MS, dk, fetchDirectoryCapabilities } from "@/lib/tutor-directory/queries";
import type { DirectoryCapabilities } from "@/lib/tutor-directory/types";
import { directoryGate } from "@/lib/tutor-directory/view";

/** The capabilities answer, kept for every directory screen and every link into it. */
export function useDirectoryCapabilities() {
  return useQuery({
    queryKey: dk.capabilities,
    queryFn: fetchDirectoryCapabilities,
    gcTime: DIRECTORY_GC_MS,
    staleTime: REFERENCE_STALE_MS,
    retry: false,
  });
}

/**
 * Nothing of the directory is drawn (not even its title) unless the API says this person may use it. A student's
 * account and a country where it is off see the same page as an address that does not exist.
 */
export function DirectoryGate({ children }: { children: (capabilities: DirectoryCapabilities) => React.ReactNode }) {
  const t = useTranslations("tutorDirectory");
  const capabilities = useDirectoryCapabilities();
  const gate = directoryGate(capabilities.data, capabilities.error);

  if (gate === "loading") return <LoadingRows rows={3} />;
  if (gate === "hidden") return <NothingHere />;
  if (gate === "error" || !capabilities.data) {
    return <ErrorNotice message={errorMessage(capabilities.error, t("loadFailed"))} onRetry={() => void capabilities.refetch()} />;
  }
  if (gate === "not-verified") {
    return (
      <div className="flex flex-col gap-6" data-testid="directory-not-verified">
        <PageHeader icon={SearchIcon} title={t("title")} />
        <EmptyNotice icon={SearchIcon}>{t("notVerified")}</EmptyNotice>
      </div>
    );
  }
  return <>{children(capabilities.data)}</>;
}
