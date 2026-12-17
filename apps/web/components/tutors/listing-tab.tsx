"use client";

import { useQueryClient } from "@tanstack/react-query";
import { Loader2Icon } from "lucide-react";
import { useTranslations } from "next-intl";
import { MediaImage } from "@/components/media/media-image";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { hasProblemCode } from "@/lib/console/errors";
import { tik } from "@/lib/tutor-inquiries/keys";
import { submitListing } from "@/lib/tutors/queries";
import type { TutorProfile } from "@/lib/tutors/types";
import { listingStep } from "@/lib/tutors/view";
import { DirectoryPreviewCard } from "./preview-card";
import { TermsCard, TermsGate } from "./terms-gate";
import { SubscriptionCard } from "./subscription-card";
import { InlineProblem, ReasonLine, ToneBadge, useApplyProfile, useTutorMutation } from "./shared";

/**
 * The listing: how the headline, text and photo read, its review state and the one button that sends it for review.
 * Plain text only (React escapes it; no links, no markup). The state and reason code are the API's.
 */
export function ListingTab({ profile }: { profile: TutorProfile }) {
  const t = useTranslations("tutors");
  const apply = useApplyProfile();
  const step = listingStep(profile);
  const queryClient = useQueryClient();
  const submit = useTutorMutation(async () => {
    try {
      return await submitListing();
    } catch (error) {
      // The API says the terms in force are not accepted (or changed): ask for them again.
      if (hasProblemCode(error, "tutor.terms_not_accepted", "tutor.terms_unavailable")) void queryClient.invalidateQueries({ queryKey: tik.terms });
      throw error;
    }
  }, apply);

  return (
    <div className="flex flex-col gap-6">
      {/* The terms are drawn once for the whole page; the gates around the buttons below only wait for them. */}
      <TermsCard />
      <Card>
        <CardHeader>
          <CardTitle className="flex flex-wrap items-center gap-3">
            {t("listing.title")}
            <ToneBadge tone={profile.listingStatus === "LISTED" ? "good" : profile.listingStatus === "SUSPENDED" ? "bad" : "neutral"} testId="tutor-listing-status">
              {t(`status.listing.${profile.listingStatus ?? "DRAFT"}`)}
            </ToneBadge>
          </CardTitle>
          <CardDescription>{t("listing.hint")}</CardDescription>
        </CardHeader>
        <CardContent className="flex flex-col gap-4">
          <section aria-label={t("listing.preview")} className="flex flex-col gap-3 rounded-2xl border p-4" data-testid="tutor-listing-preview">
            <div className="flex items-start gap-4">
              {profile.photoMediaId ? (
                <span className="grid size-20 shrink-0 place-items-center overflow-hidden rounded-2xl bg-muted">
                  <MediaImage mediaId={profile.photoMediaId} variant="THUMB" alt={t("photo.alt")} width={80} height={80} className="size-full object-cover" />
                </span>
              ) : null}
              <div className="min-w-0">
                <p className="text-lg font-bold">{profile.headline?.trim() || <span className="font-normal text-muted-foreground">{t("listing.noHeadline")}</span>}</p>
                <p className="whitespace-pre-wrap text-sm">{profile.bio?.trim() || <span className="text-muted-foreground">{t("listing.noBio")}</span>}</p>
              </div>
            </div>
          </section>
          <p role="status" className="text-sm font-medium" data-testid="tutor-listing-step" data-step={step}>
            {t(`listing.step.${step}`)}
          </p>
          {profile.listingStatus === "DRAFT" && profile.listingReasonCode ? (
            <div className="flex flex-col gap-1">
              <p className="text-sm font-medium">{t("listing.rejected")}</p>
              <ReasonLine code={profile.listingReasonCode} />
            </div>
          ) : null}
          {profile.listingStatus === "LISTED" ? <p className="text-sm text-muted-foreground">{t("listing.listedNote")}</p> : null}
          {submit.isError ? <InlineProblem error={submit.error} fallback={t("saveFailed")} /> : null}
          {step === "ready" ? (
            <TermsGate>
              <div className="flex flex-wrap items-center gap-3">
                <Button type="button" onClick={() => submit.mutate()} disabled={submit.isPending} data-testid="tutor-submit-listing">
                  {submit.isPending ? <Loader2Icon className="size-4 animate-spin" aria-hidden /> : null}
                  {t("listing.submit")}
                </Button>
              </div>
            </TermsGate>
          ) : null}
          {submit.isSuccess && step === "waiting" ? (
            <p role="status" className="text-sm font-medium text-muted-foreground">
              {t("listing.submitted")}
            </p>
          ) : null}
        </CardContent>
      </Card>
      <SubscriptionCard listingStatus={profile.listingStatus} />
      <DirectoryPreviewCard />
    </div>
  );
}
