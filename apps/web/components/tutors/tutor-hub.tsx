"use client";

import { useQuery } from "@tanstack/react-query";
import { GraduationCapIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { ErrorNotice, EmptyNotice, LoadingRows } from "@/components/console/states";
import { TutorGroupsTab } from "@/components/groups/tutor-groups-tab";
import { TutorRequestsTab } from "@/components/home/tutor-requests-tab";
import { NothingHere } from "@/components/moderation/nothing-here";
import { TutorLessonsTab } from "@/components/lessons/tutor-lessons-tab";
import { TutorWalletTab } from "@/components/lessons/tutor-wallet-tab";
import { TutorReviewsTab } from "@/components/reviews/tutor-reviews-tab";
import { PageHeader } from "@/components/school/page-header";
import { InquiriesLink } from "@/components/tutor-inquiries/entry-card";
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs";
import { errorMessage } from "@/lib/console/errors";
import { hasProblemCode } from "@/lib/console/errors";
import { GROUPS_GC_MS, fetchMyClasses, gk } from "@/lib/groups/queries";
import { TUTOR_GC_MS, fetchCapabilities, fetchProfile, tk } from "@/lib/tutors/queries";
import { tutorGate, verificationTone } from "@/lib/tutors/view";
import { REVIEWS_GC_MS, fetchTutorReviews, rvk } from "@/lib/reviews/queries";
import { fetchMyServices, tgk } from "@/lib/tutoring/queries";
import { CreateProfile } from "./create-profile";
import { ListingTab } from "./listing-tab";
import { ProfileTab } from "./profile-tab";
import { ServicesTab } from "./services-tab";
import { QualificationsTab } from "./qualifications-tab";
import { ToneBadge } from "./shared";
import { TeachingTab } from "./teaching-tab";
import { VerificationTab } from "./verification-tab";

/**
 * The tutor's own area. Everything is decided by what `GET /tutors/capabilities` answers: directory off for the
 * country (`enabled=false`) shows nothing about tutors, an account that may not become a tutor is told so, and an
 * account without a profile is offered the one form that creates it. What a tutor typed or uploaded lives in TanStack
 * memory for a few minutes and nowhere else (no storage, address, title, toast or log).
 */
export function TutorHub({ userId, initialTab }: { userId: string; initialTab?: string | undefined }) {
  const t = useTranslations("tutors");
  const capabilities = useQuery({ queryKey: tk.capabilities, queryFn: fetchCapabilities, gcTime: TUTOR_GC_MS, retry: false });
  const gate = tutorGate(capabilities.data);

  if (capabilities.isError) {
    return <ErrorNotice message={errorMessage(capabilities.error, t("loadFailed"))} onRetry={() => void capabilities.refetch()} />;
  }
  if (gate === "loading") return <LoadingRows rows={3} />;
  if (gate === "hidden") return <NothingHere />;
  if (gate === "unavailable") {
    return (
      <div className="flex flex-col gap-6">
        <PageHeader icon={GraduationCapIcon} title={t("title")} />
        <EmptyNotice icon={GraduationCapIcon}>{t("notEligible")}</EmptyNotice>
      </div>
    );
  }
  if (gate === "create") return <CreateProfile countryCode={capabilities.data?.countryCode ?? ""} />;
  return <ProfileArea userId={userId} initialTab={initialTab} />;
}

const TABS = ["profile", "teaching", "services", "groups", "lessons", "reviews", "home", "wallet", "qualifications", "verification", "listing"] as const;

function ProfileArea({ userId, initialTab }: { userId: string; initialTab: string | undefined }) {
  const t = useTranslations("tutors");
  const profile = useQuery({ queryKey: tk.profile, queryFn: fetchProfile, gcTime: TUTOR_GC_MS, retry: false });
  const services = useQuery({ queryKey: tgk.services, queryFn: fetchMyServices, gcTime: TUTOR_GC_MS, retry: false });
  const homeOpen = services.data?.homeEnabled === true;
  // "Group classes" is offered once the API lets this tutor read their classes (it answers 403 `tutoring.group_classes_disabled` while the
  // platform has them off) and where a link (a notification, Back) opens it directly. The tab's own read is the same query.
  const classes = useQuery({ queryKey: gk.mine, queryFn: fetchMyClasses, gcTime: GROUPS_GC_MS, refetchOnWindowFocus: false, retry: false, retryOnMount: false });
  const groupsOpen = classes.isSuccess || (classes.isError && !hasProblemCode(classes.error, "tutoring.group_classes_disabled") && initialTab === "groups");

  // "Reviews" is offered once the API says reviews are on in the tutor's country (the summary's `reviewsEnabled`) and where a link opens it.
  const reviews = useQuery({ queryKey: rvk.probe, queryFn: () => fetchTutorReviews(undefined), gcTime: REVIEWS_GC_MS, refetchOnWindowFocus: false, retry: false });
  const reviewsOpen = reviews.data?.summary?.reviewsEnabled === true || initialTab === "reviews";

  if (profile.isError) {
    return <ErrorNotice message={errorMessage(profile.error, t("loadFailed"))} onRetry={() => void profile.refetch()} />;
  }
  if (!profile.data) return <LoadingRows rows={3} />;
  const data = profile.data;
  // "Home requests" is offered once the platform has home lessons open (the services answer's `homeEnabled`) and where a link (a
  // notification, Back) opens it directly. The API decides every call again.
  const tabs = TABS.filter((tab) => (tab !== "home" || homeOpen || initialTab === "home") && (tab !== "groups" || groupsOpen || initialTab === "groups") && (tab !== "reviews" || reviewsOpen));

  return (
    <div className="flex flex-col gap-6" data-testid="tutor-area">
      <PageHeader
        icon={GraduationCapIcon}
        title={t("title")}
        description={t("subtitle")}
        actions={
          <div className="flex flex-wrap items-center gap-2">
            <InquiriesLink />
            <ToneBadge tone={verificationTone(data.verificationStatus)}>{t(`status.verification.${data.verificationStatus ?? "UNVERIFIED"}`)}</ToneBadge>
          </div>
        }
      />
      {data.returnedToReview ? (
        <p role="status" className="rounded-xl border border-warning/50 bg-warning/10 p-3 text-sm font-medium" data-testid="tutor-returned">
          {t("returnedToReview")}
        </p>
      ) : null}
      <Tabs defaultValue={TABS.find((tab) => tab === initialTab) ?? "profile"}>
        {/* One row that scrolls sideways on a phone (up to eleven tabs would otherwise wrap into four rows); it wraps again from `md`. */}
        <TabsList aria-label={t("tabs.label")} className="w-full flex-nowrap justify-start gap-1 overflow-x-auto group-data-[orientation=horizontal]/tabs:h-auto md:flex-wrap md:overflow-visible">
          {tabs.map((tab) => (
            <TabsTrigger key={tab} value={tab} className="h-11 flex-none px-4">
              {t(`tabs.${tab}`)}
            </TabsTrigger>
          ))}
        </TabsList>
        <TabsContent value="profile">
          <ProfileTab profile={data} />
        </TabsContent>
        <TabsContent value="teaching">
          <TeachingTab profile={data} />
        </TabsContent>
        <TabsContent value="services">
          <ServicesTab profile={data} />
        </TabsContent>
        <TabsContent value="groups">
          <TutorGroupsTab profile={data} userId={userId} />
        </TabsContent>
        <TabsContent value="lessons">
          <TutorLessonsTab />
        </TabsContent>
        <TabsContent value="reviews">
          <TutorReviewsTab />
        </TabsContent>
        <TabsContent value="home">
          <TutorRequestsTab />
        </TabsContent>
        <TabsContent value="wallet">
          <TutorWalletTab />
        </TabsContent>
        <TabsContent value="qualifications">
          <QualificationsTab profile={data} userId={userId} />
        </TabsContent>
        <TabsContent value="verification">
          <VerificationTab userId={userId} />
        </TabsContent>
        <TabsContent value="listing">
          <ListingTab profile={data} />
        </TabsContent>
      </Tabs>
    </div>
  );
}
