import { notFound } from "next/navigation";
import { getTranslations } from "next-intl/server";
import { Suspense } from "react";
import { CertificateTexts } from "@/components/certificates/certificate-texts";
import { ClassCertificatesView } from "@/components/certificates/class-certificates";
import { Skeleton } from "@/components/ui/skeleton";
import { isUuid } from "@/lib/feed/ids";

// The title is the fixed words "Print certificates": no class, badge or name.
export async function generateMetadata() {
  const t = await getTranslations("school.certificates.sheet");
  return { title: t("title") };
}

export default function ClassCertificatesPage({ params, searchParams }: PageProps<"/[locale]/s/[school]/classes/[classId]/certificates">) {
  // `classId` and `?badge=` are runtime data, so they are read inside Suspense (cacheComponents).
  return (
    <Suspense fallback={<Skeleton className="h-96 rounded-2xl" />}>
      <Sheet params={params} searchParams={searchParams} />
    </Suspense>
  );
}

async function Sheet({
  params,
  searchParams,
}: {
  params: PageProps<"/[locale]/s/[school]/classes/[classId]/certificates">["params"];
  searchParams: PageProps<"/[locale]/s/[school]/classes/[classId]/certificates">["searchParams"];
}) {
  const [{ classId }, query] = await Promise.all([params, searchParams]);
  if (!isUuid(classId)) notFound();
  // The badge is an id and nothing else; anything that is not one is "no badge chosen yet".
  const badge = typeof query.badge === "string" && isUuid(query.badge) ? query.badge : undefined;
  return (
    <CertificateTexts>
      <ClassCertificatesView classId={classId} badgeId={badge} />
    </CertificateTexts>
  );
}
