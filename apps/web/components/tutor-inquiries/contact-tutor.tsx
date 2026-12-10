"use client";

import { FlagIcon, MessageSquarePlusIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { ReportDialog } from "@/components/moderation/report-dialog";
import { Button } from "@/components/ui/button";
import { Link } from "@/i18n/navigation";
import type { DirectoryProfile } from "@/lib/tutor-directory/types";
import { pausedListing, showsContact, showsInquiryEntry } from "@/lib/tutor-inquiries/view";
import { StartInquiryDialog } from "./start-dialog";
import { useInquiryCapabilities } from "./use-inquiries";

/**
 * What a family can do from a tutor's public profile: "Contact this tutor" and "Report this tutor". The contact button is
 * drawn only when `GET /tutor-inquiries/capabilities` says this person may start an inquiry (a child's account never gets
 * there: the API answers 404) and the listing is taking learners; a tutor who is paused shows one sentence instead. The API
 * decides again at the first message and its refusals are shown in its own words. Report goes through the one `ReportDialog`.
 */
export function ProfileActions({ tutorId, profile }: { tutorId: string; profile: DirectoryProfile }) {
  const t = useTranslations("tutorInquiries.profile");
  const capabilities = useInquiryCapabilities();
  const [dialog, setDialog] = useState<"start" | "report" | null>(null);
  const contact = showsContact(capabilities.data, profile);
  const paused = pausedListing(capabilities.data, profile);

  return (
    <section aria-label={t("actions")} className="flex flex-col gap-3 rounded-2xl border bg-card p-4" data-testid="profile-actions">
      {paused ? (
        <p role="status" className="text-sm font-medium" data-testid="profile-paused">
          {t("paused")}
        </p>
      ) : null}
      <div className="flex flex-wrap items-center gap-2">
        {contact ? (
          <Button type="button" onClick={() => setDialog("start")} data-testid="contact-tutor">
            <MessageSquarePlusIcon aria-hidden />
            {t("contact")}
          </Button>
        ) : null}
        {showsInquiryEntry(capabilities.data) ? (
          <Button asChild variant="outline" data-testid="profile-my-inquiries">
            <Link href="/tutor-inquiries">{t("myInquiries")}</Link>
          </Button>
        ) : null}
        <Button type="button" variant="ghost" className="min-h-11" onClick={() => setDialog("report")} data-testid="report-tutor">
          <FlagIcon aria-hidden />
          {t("report")}
        </Button>
      </div>
      {dialog === "start" && capabilities.data ? <StartInquiryDialog tutorId={tutorId} profile={profile} capabilities={capabilities.data} onClose={() => setDialog(null)} /> : null}
      {dialog === "report" ? <ReportDialog target={{ type: "TUTOR_PROFILE", id: tutorId }} platform onClose={() => setDialog(null)} /> : null}
    </section>
  );
}
