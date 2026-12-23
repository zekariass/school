import { getTranslations } from "next-intl/server";
import { Suspense } from "react";
import { AppHeader } from "@/components/app-header";
import { SiteHeader } from "@/components/site-header";
import { MyIdCards } from "@/components/idcards/family-cards";
import { requireSession } from "@/lib/server/dal";

/** The title is the fixed words "My ID card": a name or a number never reaches it. */
export async function generateMetadata() {
  const t = await getTranslations("nav");
  return { title: t("idcard") };
}

/** The signed-in person's own cards, as a student or a staff member: state, number, photo and validity, never a QR. */
export default function MyIdCardPage() {
  return (
    <Suspense fallback={<SiteHeader />}>
      <Page />
    </Suspense>
  );
}

async function Page() {
  const me = await requireSession();
  return (
    <>
      <AppHeader me={me} />
      <main id="main" className="mx-auto flex w-full max-w-3xl flex-1 flex-col gap-6 px-3 md:px-8 py-6">
        <MyIdCards />
      </main>
    </>
  );
}
