import { getTranslations } from "next-intl/server";
import { SmsView } from "@/components/console/sms-view";

export async function generateMetadata() {
  const t = await getTranslations("console.nav");
  return { title: t("sms") };
}

export default function SmsPage() {
  return <SmsView />;
}
