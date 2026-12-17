import { notFound } from "next/navigation";
import { getTranslations } from "next-intl/server";
import { PlaceDetail } from "@/components/groups/place-detail";
import { TutoringPage } from "@/components/tutoring/tutoring-page";
import { isUuid } from "@/lib/feed/ids";

export async function generateMetadata() {
  const t = await getTranslations("groupClasses.home.place");
  // The document title is fixed: it never carries a class, a tutor's or a child's name, an area or a venue.
  return { title: t("pageTitle") };
}

/** One request or place of the family in a HOME class. `placeId` is runtime data, read inside Suspense, and the only thing in the address. */
export default function PlacePage({ params }: PageProps<"/[locale]/tutoring/group-places/[placeId]">) {
  return (
    <TutoringPage>
      <Place params={params} />
    </TutoringPage>
  );
}

async function Place({ params }: { params: PageProps<"/[locale]/tutoring/group-places/[placeId]">["params"] }) {
  const { placeId } = await params;
  if (!isUuid(placeId)) notFound();
  return <PlaceDetail placeId={placeId} />;
}
