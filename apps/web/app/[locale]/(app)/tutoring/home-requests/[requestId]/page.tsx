import { notFound } from "next/navigation";
import { getTranslations } from "next-intl/server";
import { FamilyRequestDetail } from "@/components/home/family-request-detail";
import { TutoringPage } from "@/components/tutoring/tutoring-page";
import { isUuid } from "@/lib/feed/ids";

export async function generateMetadata() {
  const t = await getTranslations("home.detail");
  // The document title is fixed: it never carries a tutor's name, a child's name, an area or an address.
  return { title: t("pageTitle") };
}

/** One home request of the family. `requestId` is runtime data, read inside Suspense, and the only thing in the address. */
export default function HomeRequestPage({ params }: PageProps<"/[locale]/tutoring/home-requests/[requestId]">) {
  return (
    <TutoringPage>
      <Request params={params} />
    </TutoringPage>
  );
}

async function Request({ params }: { params: PageProps<"/[locale]/tutoring/home-requests/[requestId]">["params"] }) {
  const { requestId } = await params;
  if (!isUuid(requestId)) notFound();
  return <FamilyRequestDetail requestId={requestId} />;
}
