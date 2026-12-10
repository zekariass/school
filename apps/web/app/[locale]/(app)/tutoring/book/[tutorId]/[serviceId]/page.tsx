import { getTranslations } from "next-intl/server";
import { ConfirmView } from "@/components/lessons/confirm-view";
import { TutoringPage } from "@/components/tutoring/tutoring-page";
import { parseBookingLink } from "@/lib/lessons/rules";

export async function generateMetadata() {
  const t = await getTranslations("lessons.confirm");
  // The document title never carries a tutor's or a child's name.
  return { title: t("pageTitle") };
}

type BookPageProps = PageProps<"/[locale]/tutoring/book/[tutorId]/[serviceId]">;

/**
 * The confirm page of a lesson. The address holds the tutor's id, the service's id, the start instant and the length (all read
 * inside Suspense, as runtime data) and never a name; anything else in it is no booking at all.
 */
export default function BookPage({ params, searchParams }: BookPageProps) {
  return (
    <TutoringPage>
      <Confirm params={params} searchParams={searchParams} />
    </TutoringPage>
  );
}

async function Confirm({ params, searchParams }: { params: BookPageProps["params"]; searchParams: BookPageProps["searchParams"] }) {
  const [{ tutorId, serviceId }, query] = await Promise.all([params, searchParams]);
  const one = (value: string | string[] | undefined) => (typeof value === "string" ? value : undefined);
  return <ConfirmView link={parseBookingLink({ tutorId, serviceId, start: one(query.start), minutes: one(query.minutes) })} />;
}
