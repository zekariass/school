"use client";

import { useQuery } from "@tanstack/react-query";
import { ArrowLeftIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { ErrorNotice, LoadingRows } from "@/components/console/states";
import { useDisplayPlace } from "@/components/display-context";
import { NothingHere } from "@/components/moderation/nothing-here";
import { ProfileActions } from "@/components/tutor-inquiries/contact-tutor";
import { HomeRequestPanel } from "@/components/home/request-panel";
import { LessonBookingPanel } from "@/components/lessons/booking-entry";
import { PROFILE_REVIEWS_ID, ProfileReviews } from "@/components/reviews/public-reviews";
import { ACTION_BAR_PAGE_PADDING, ACTION_PANEL_ID, PanelActionBar, goToPanel } from "@/components/tutoring/panel-action-bar";
import { SaveTutorButton } from "@/components/tutoring/save-button";
import { useStartingPriceText } from "@/components/tutoring/service-kind";
import { ShareButton } from "@/components/tutoring/share-button";
import { useProblemText } from "@/components/tutors/shared";
import { Button } from "@/components/ui/button";
import { Link } from "@/i18n/navigation";
import { cn } from "@/lib/utils";
import { ApiRequestError } from "@/lib/api-error";
import { homeServices, onlineServices } from "@/lib/home/services";
import { lowestPrice, offeredServices } from "@/lib/tutoring/services";
import { COUNTED_READ, dk, fetchDirectoryTutor } from "@/lib/tutor-directory/queries";
import { DirectoryGate } from "./gate";
import { ProfileView } from "./profile-view";

/** One tutor's public profile. The API answers 404 for anybody who is not in the directory, whatever the reason. */
export function DirectoryTutor({ tutorId, today, now }: { tutorId: string; today?: string; now?: number }) {
  return <DirectoryGate>{() => <Profile tutorId={tutorId} {...(today ? { today } : {})} {...(now ? { now } : {})} />}</DirectoryGate>;
}

function Profile({ tutorId, today, now }: { tutorId: string; today?: string; now?: number }) {
  const t = useTranslations("tutorDirectory");
  const tp = useTranslations("tutoring.panel");
  const th = useTranslations("home.panel");
  const problemText = useProblemText();
  const place = useDisplayPlace();
  const startingText = useStartingPriceText();
  const profile = useQuery({ queryKey: dk.profile(tutorId), queryFn: () => fetchDirectoryTutor(tutorId), ...COUNTED_READ });

  // A 404 replaces the whole page, even over an answer still in memory: the tutor is no longer there.
  if (profile.error instanceof ApiRequestError && profile.error.status === 404) return <NothingHere />;

  // The person's own zone (D42); only before the place is known does the browser's stand in.
  const viewerZone = place?.timeZone ?? Intl.DateTimeFormat().resolvedOptions().timeZone;
  const data = profile.data;
  const subjectNames = (data?.subjects ?? []).map((subject) => subject.name ?? "").filter(Boolean);
  // The bar below `lg` leads to the panel the page shows: the booking panel for an online service, else the request panel for a home one.
  const bookable = offeredServices(onlineServices(data?.services));
  const barLabel = bookable.length > 0 ? tp("title") : homeServices(data?.services).length > 0 ? th("request") : null;

  return (
    <div className={cn("flex flex-col gap-4", barLabel && ACTION_BAR_PAGE_PADDING)}>
      <div>
        <Button asChild variant="ghost" className="min-h-11">
          <Link href="/tutor-directory">
            <ArrowLeftIcon className="size-4 rtl:rotate-180" aria-hidden />
            {t("back")}
          </Link>
        </Button>
      </div>
      {profile.isError ? <ErrorNotice message={problemText(profile.error, t("loadFailed"))} onRetry={() => void profile.refetch()} /> : null}
      {data ? (
        <div className="grid items-start gap-6 lg:grid-cols-[minmax(0,1fr)_24rem]">
          <div className="flex min-w-0 flex-col gap-4">
            <ProfileView
              profile={data}
              // The panel below shows times in the viewer's zone; the tutor's usual weekly times (in theirs) would be a second list in another zone.
              showAvailability={bookable.length === 0}
              onOpenReviews={() => goToPanel(PROFILE_REVIEWS_ID)}
              actions={
                <>
                  <SaveTutorButton tutorId={tutorId} name={data.displayName ?? ""} saved={data.saved} labelled />
                  <ShareButton tutorId={tutorId} />
                </>
              }
            />
            <ProfileReviews tutorId={tutorId} rating={data.rating} />
            {/* With a booking panel it offers "Message tutor" and this block keeps the pause notice, the inbox link and Report;
                a tutor without an individual service has no panel, so the contact button stays here. */}
            <ProfileActions tutorId={tutorId} profile={data} hideContact={offeredServices(data.services).length > 0} />
          </div>
          <aside id={ACTION_PANEL_ID} tabIndex={-1} aria-label={t("profile.booking")} className="flex scroll-mt-24 flex-col gap-4 outline-none lg:sticky lg:top-24">
            {/* An online service is booked in the booking panel; a HOME service is asked for with a request (no time grid, no price,
                no payment on the platform). A tutor with both gets both panels, and "Message tutor" sits in the first. */}
            <LessonBookingPanel
              tutorId={tutorId}
              services={onlineServices(data.services)}
              subjects={subjectNames}
              acceptingLearners={data.settings?.acceptingLearners}
              viewerZone={viewerZone}
              {...(today ? { today } : {})}
            />
            <HomeRequestPanel
              tutorId={tutorId}
              services={data.services}
              subjects={subjectNames}
              acceptingLearners={data.settings?.acceptingLearners}
              viewerZone={viewerZone}
              withMessage={offeredServices(onlineServices(data.services)).length === 0}
              {...(now ? { now } : {})}
            />
          </aside>
        </div>
      ) : profile.isError ? null : (
        <LoadingRows rows={4} />
      )}
      {data && barLabel ? <PanelActionBar label={barLabel} detail={bookable.length > 0 ? startingText(lowestPrice(bookable)) : null} /> : null}
    </div>
  );
}
