"use client";

import { useQuery } from "@tanstack/react-query";
import { ArrowLeftIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { ErrorNotice, LoadingRows } from "@/components/console/states";
import { NothingHere } from "@/components/moderation/nothing-here";
import { useProblemText } from "@/components/tutors/shared";
import { ProfileActions } from "@/components/tutor-inquiries/contact-tutor";
import { Button } from "@/components/ui/button";
import { Link } from "@/i18n/navigation";
import { ApiRequestError } from "@/lib/api-error";
import { COUNTED_READ, dk, fetchDirectoryTutor } from "@/lib/tutor-directory/queries";
import { DirectoryGate } from "./gate";
import { ProfileView } from "./profile-view";

/** One tutor's public profile. The API answers 404 for anybody who is not in the directory, whatever the reason. */
export function DirectoryTutor({ tutorId }: { tutorId: string }) {
  return <DirectoryGate>{() => <Profile tutorId={tutorId} />}</DirectoryGate>;
}

function Profile({ tutorId }: { tutorId: string }) {
  const t = useTranslations("tutorDirectory");
  const problemText = useProblemText();
  const profile = useQuery({ queryKey: dk.profile(tutorId), queryFn: () => fetchDirectoryTutor(tutorId), ...COUNTED_READ });

  // A 404 replaces the whole page, even over an answer still in memory: the tutor is no longer there.
  if (profile.error instanceof ApiRequestError && profile.error.status === 404) return <NothingHere />;

  return (
    <div className="flex flex-col gap-4">
      <div>
        <Button asChild variant="ghost" className="min-h-11">
          <Link href="/tutor-directory">
            <ArrowLeftIcon className="size-4 rtl:rotate-180" aria-hidden />
            {t("back")}
          </Link>
        </Button>
      </div>
      {profile.isError ? <ErrorNotice message={problemText(profile.error, t("loadFailed"))} onRetry={() => void profile.refetch()} /> : null}
      {profile.data ? (
        <>
          <ProfileView profile={profile.data} />
          <ProfileActions tutorId={tutorId} profile={profile.data} />
        </>
      ) : profile.isError ? null : (
        <LoadingRows rows={4} />
      )}
    </div>
  );
}
