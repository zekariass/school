import { notFound } from "next/navigation";
import { getTranslations } from "next-intl/server";
import { TutorRequestDetail } from "@/components/home/tutor-request-detail";
import { TutorShell } from "@/components/tutors/tutor-shell";
import { isUuid } from "@/lib/feed/ids";

export async function generateMetadata() {
  const t = await getTranslations("home.tutor");
  // The document title is fixed: it never carries a child's name, an area or an address.
  return { title: t("pageTitle") };
}

/** One home request as the tutor sees it. `requestId` is runtime data, read inside Suspense (the shell has one), and the only thing in the address. */
export default function TutorHomeRequestPage({ params }: PageProps<"/[locale]/tutor/home-requests/[requestId]">) {
  return (
    <TutorShell>
      <Request params={params} />
    </TutorShell>
  );
}

async function Request({ params }: { params: PageProps<"/[locale]/tutor/home-requests/[requestId]">["params"] }) {
  const { requestId } = await params;
  if (!isUuid(requestId)) notFound();
  return <TutorRequestDetail requestId={requestId} />;
}
