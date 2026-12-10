import { notFound } from "next/navigation";
import { getTranslations } from "next-intl/server";
import { Suspense } from "react";
import { OpsBookingDetail } from "@/components/console/lessons-booking-detail";
import { Skeleton } from "@/components/ui/skeleton";
import { isUuid } from "@/lib/feed/ids";

export async function generateMetadata() {
  const t = await getTranslations("console.nav");
  // The document title never carries an id, a status or what a family wrote.
  return { title: t("tutoringBookings") };
}

/** `bookingId` is runtime data, read inside Suspense. It is the only thing in the address. */
export default function OpsBookingPage({ params }: PageProps<"/[locale]/platform/tutoring/bookings/[bookingId]">) {
  return (
    <Suspense fallback={<Skeleton className="h-96 rounded-2xl" />}>
      <Detail params={params} />
    </Suspense>
  );
}

async function Detail({ params }: { params: PageProps<"/[locale]/platform/tutoring/bookings/[bookingId]">["params"] }) {
  const { bookingId } = await params;
  if (!isUuid(bookingId)) notFound();
  return <OpsBookingDetail bookingId={bookingId} />;
}
