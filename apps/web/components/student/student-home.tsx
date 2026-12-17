"use client";

import { useTranslations } from "next-intl";
import { EmptyNotice } from "@/components/console/states";
import { StudentFeed } from "@/components/feed/family-feed";
import { FeedBanner } from "@/components/feed/feed-banner";

/**
 * The student's home: a greeting and the class feed, nothing else. Points, attendance, results, portfolio, messages and the
 * calendar each have their own place in the student navigation (`StudentNav`), so the home stays one thing to read.
 */
export function StudentHome({ hasSchool, name }: { hasSchool: boolean; name: string }) {
  const t = useTranslations("family.points");
  const hero = <FeedBanner as="h1" titleId="student-feed-title" icon="👋" title={t("studentHello", { name })} subtitle={t("studentLead")} />;
  return (
    <div className="mx-auto flex w-full max-w-6xl flex-col gap-6">
      {hasSchool ? (
        <StudentFeed intro={hero} />
      ) : (
        <div className="mx-auto flex w-full max-w-3xl flex-col gap-6">
          {hero}
          <EmptyNotice>{t("noSchool")}</EmptyNotice>
        </div>
      )}
    </div>
  );
}
