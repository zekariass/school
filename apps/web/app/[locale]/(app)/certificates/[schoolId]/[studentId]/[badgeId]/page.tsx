import { notFound } from "next/navigation";
import { getTranslations } from "next-intl/server";
import { Suspense } from "react";
import { AppHeader } from "@/components/app-header";
import { CertificatePrint } from "@/components/certificates/certificate-print";
import { CertificateTexts } from "@/components/certificates/certificate-texts";
import { SiteHeader } from "@/components/site-header";
import { isUuid } from "@/lib/feed/ids";
import { requireSession } from "@/lib/server/dal";

/** The title is the fixed word "Certificate": a name never reaches it. */
export async function generateMetadata() {
  const t = await getTranslations("certificates.defaults");
  return { title: t("documentTitle") };
}

/** One earned badge's certificate, for staff, students and guardians. Only ids are in the address; the API says who may open it. */
export default function CertificatePage({ params }: PageProps<"/[locale]/certificates/[schoolId]/[studentId]/[badgeId]">) {
  // The ids are runtime data: read inside Suspense (cacheComponents).
  return (
    <Suspense fallback={<SiteHeader />}>
      <Sheet params={params} />
    </Suspense>
  );
}

async function Sheet({ params }: { params: PageProps<"/[locale]/certificates/[schoolId]/[studentId]/[badgeId]">["params"] }) {
  const { schoolId, studentId, badgeId } = await params;
  // All three go into API paths: only well-formed ids pass.
  if (!isUuid(schoolId) || !isUuid(studentId) || !isUuid(badgeId)) notFound();
  const me = await requireSession();
  return (
    <>
      <AppHeader me={me} />
      <main id="main" className="mx-auto flex w-full max-w-6xl flex-1 flex-col px-4 py-6 print:max-w-none print:p-0">
        <CertificateTexts>
          <CertificatePrint schoolId={schoolId} studentId={studentId} badgeId={badgeId} />
        </CertificateTexts>
      </main>
    </>
  );
}
