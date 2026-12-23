import { notFound } from "next/navigation";
import { getTranslations } from "next-intl/server";
import { Suspense } from "react";
import { AppHeader } from "@/components/app-header";
import { SiteHeader } from "@/components/site-header";
import { ConversationView } from "@/components/tutor-inquiries/conversation-view";
import { Skeleton } from "@/components/ui/skeleton";
import { isUuid } from "@/lib/feed/ids";
import { requireSession } from "@/lib/server/dal";

export async function generateMetadata() {
  const t = await getTranslations("tutorInquiries");
  // The document title is fixed: it never carries a name, a subject or a word of the conversation.
  return { title: t("title") };
}

/** One tutor conversation. `inquiryId` is runtime data, read inside Suspense, and the only thing in the address. */
export default function TutorInquiryPage({ params }: PageProps<"/[locale]/tutor-inquiries/[inquiryId]">) {
  return (
    <Suspense fallback={<SiteHeader />}>
      <Conversation params={params} />
    </Suspense>
  );
}

async function Conversation({ params }: { params: PageProps<"/[locale]/tutor-inquiries/[inquiryId]">["params"] }) {
  const [{ inquiryId }, me] = await Promise.all([params, requireSession()]);
  if (!isUuid(inquiryId)) notFound();
  return (
    <>
      <AppHeader me={me} />
      <main id="main" className="mx-auto flex w-full max-w-3xl flex-1 flex-col gap-6 px-3 md:px-8 py-8">
        <Suspense fallback={<Skeleton className="h-96 rounded-2xl" />}>
          <ConversationView inquiryId={inquiryId} />
        </Suspense>
      </main>
    </>
  );
}
