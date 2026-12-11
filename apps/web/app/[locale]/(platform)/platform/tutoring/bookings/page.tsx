import { getTranslations } from "next-intl/server";
import { OpsBookingsView } from "@/components/console/lessons-bookings-view";

export async function generateMetadata() {
  const t = await getTranslations("console.nav");
  // The title never carries an id, a status or an amount.
  return { title: t("tutoringBookings") };
}

export default function OpsBookingsPage() {
  return <OpsBookingsView />;
}
