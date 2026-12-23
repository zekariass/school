import { getTranslations } from "next-intl/server";
import { Suspense } from "react";
import { AppHeader } from "@/components/app-header";
import { SiteHeader } from "@/components/site-header";
import { InquiryInbox } from "@/components/tutor-inquiries/inbox-view";
import { Skeleton } from "@/components/ui/skeleton";
import { requireSession } from "@/lib/server/dal";

export async function generateMetadata() {
  const t = await getTranslations("tutorInquiries");
  // The document title is fixed: it never carries a name, a subject or a word of a conversation.
  return { title: t("title") };
}

/** Inquiries to and from tutors. The API decides who has a side in it; the address carries nothing. */
export default function TutorInquiriesPage() {
  return (
    <Suspense fallback={<SiteHeader />}>
      <Inbox />
    </Suspense>
  );
}

async function Inbox() {
  const me = await requireSession();
  return (
    <>
      <AppHeader me={me} />
      <main id="main" className="mx-auto flex w-full max-w-4xl flex-1 flex-col gap-6 px-3 md:px-8 py-8">
        <Suspense fallback={<Skeleton className="h-96 rounded-2xl" />}>
          <InquiryInbox />
        </Suspense>
      </main>
    </>
  );
}
