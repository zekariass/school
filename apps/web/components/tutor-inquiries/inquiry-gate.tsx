"use client";

import { MessagesSquareIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { EmptyNotice, ErrorNotice, LoadingRows } from "@/components/console/states";
import { NothingHere } from "@/components/moderation/nothing-here";
import { PageHeader } from "@/components/school/page-header";
import { errorMessage } from "@/lib/console/errors";
import type { InquiryCapabilities } from "@/lib/tutor-inquiries/types";
import { inquiryGate } from "@/lib/tutor-inquiries/view";
import { useInquiryCapabilities } from "./use-inquiries";

/**
 * Nothing about conversations with tutors is drawn (not even a title) unless `GET /tutor-inquiries/capabilities` answers.
 * A 404 (a child's account, a country where the directory is off) looks like a page that does not exist. A person who is
 * neither a verified adult nor a tutor gets one sentence.
 */
export function InquiryGate({ children }: { children: (capabilities: InquiryCapabilities) => React.ReactNode }) {
  const t = useTranslations("tutorInquiries");
  const capabilities = useInquiryCapabilities();
  const gate = inquiryGate(capabilities.data, capabilities.error);

  if (gate === "loading") return <LoadingRows rows={3} />;
  if (gate === "hidden") return <NothingHere />;
  if (gate === "error" || !capabilities.data) {
    return <ErrorNotice message={errorMessage(capabilities.error, t("loadFailed"))} onRetry={() => void capabilities.refetch()} />;
  }
  if (gate === "closed") {
    return (
      <div className="flex flex-col gap-6" data-testid="inquiries-closed">
        <PageHeader icon={MessagesSquareIcon} title={t("title")} />
        <EmptyNotice icon={MessagesSquareIcon}>{t("notAvailable")}</EmptyNotice>
      </div>
    );
  }
  return <>{children(capabilities.data)}</>;
}
