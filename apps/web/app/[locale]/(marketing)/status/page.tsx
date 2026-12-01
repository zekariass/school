import { getTranslations } from "next-intl/server";
import { StatusView } from "./status-view";

export async function generateMetadata() {
  const t = await getTranslations("status");
  return { title: t("title") };
}

export default function StatusPage() {
  return (
    <div className="mx-auto flex w-full max-w-5xl flex-1 flex-col px-4 py-10">
      <StatusView />
    </div>
  );
}
