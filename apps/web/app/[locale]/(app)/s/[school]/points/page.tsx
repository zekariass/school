import { getTranslations } from "next-intl/server";
import { CertificateTexts } from "@/components/certificates/certificate-texts";
import { PointsView } from "@/components/points/points-view";

export async function generateMetadata() {
  const t = await getTranslations("nav");
  return { title: t("points") };
}

export default function PointsPage() {
  // The certificate editor's preview needs the default sentences of every language (a few hundred bytes, built on the server).
  return (
    <CertificateTexts>
      <PointsView />
    </CertificateTexts>
  );
}
