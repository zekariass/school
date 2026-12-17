import { notFound } from "next/navigation";
import { getTranslations } from "next-intl/server";
import { LessonDetail } from "@/components/lessons/lesson-detail";
import { TutoringPage } from "@/components/tutoring/tutoring-page";
import { isUuid } from "@/lib/feed/ids";

export async function generateMetadata() {
  const t = await getTranslations("lessons.detail");
  // The document title is fixed: it never carries a tutor's or a child's name.
  return { title: t("pageTitle") };
}

/** One lesson of the family (its pay step, details and actions). `bookingId` is runtime data, read inside Suspense, and the only thing in the address. */
export default function LessonPage({ params }: PageProps<"/[locale]/tutoring/lessons/[bookingId]">) {
  return (
    <TutoringPage>
      <Lesson params={params} />
    </TutoringPage>
  );
}

async function Lesson({ params }: { params: PageProps<"/[locale]/tutoring/lessons/[bookingId]">["params"] }) {
  const { bookingId } = await params;
  if (!isUuid(bookingId)) notFound();
  return <LessonDetail bookingId={bookingId} />;
}
