import { notFound } from "next/navigation";
import { getTranslations } from "next-intl/server";
import { ReceiptView } from "@/components/lessons/receipt-view";
import { TutoringPage } from "@/components/tutoring/tutoring-page";
import { isUuid } from "@/lib/feed/ids";

export async function generateMetadata() {
  const t = await getTranslations("lessons.receipt");
  // The document title is fixed: it never carries a tutor's name, a child's name, an amount or a reference.
  return { title: t("pageTitle") };
}

/** The printable receipt of one paid lesson. `bookingId` is runtime data, read inside Suspense, and the only thing in the address. */
export default function LessonReceiptPage({ params }: PageProps<"/[locale]/tutoring/lessons/[bookingId]/receipt">) {
  return (
    <TutoringPage>
      <Receipt params={params} />
    </TutoringPage>
  );
}

async function Receipt({ params }: { params: PageProps<"/[locale]/tutoring/lessons/[bookingId]/receipt">["params"] }) {
  const { bookingId } = await params;
  if (!isUuid(bookingId)) notFound();
  return <ReceiptView bookingId={bookingId} />;
}
