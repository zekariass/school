import { getTranslations } from "next-intl/server";
import { FeesShell } from "@/components/fees/fees-shell";

export async function generateMetadata() {
  const t = await getTranslations("nav");
  return { title: t("fees") };
}

/** Every fee page of a school shares this frame: the header, the row of sections and the "not switched on" notice. */
export default function FeesLayout({ children }: { children: React.ReactNode }) {
  return <FeesShell>{children}</FeesShell>;
}
