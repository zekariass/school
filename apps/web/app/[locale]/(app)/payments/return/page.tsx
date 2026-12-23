import { getTranslations } from "next-intl/server";
import { Suspense } from "react";
import { AppHeader } from "@/components/app-header";
import { PaymentReturn } from "@/components/fees/payment-return";
import { SiteHeader } from "@/components/site-header";
import { requireSession } from "@/lib/server/dal";

export async function generateMetadata() {
  const t = await getTranslations("family.fees.paymentReturn");
  return { title: t("pageTitle") };
}

/**
 * Where a payment provider sends the payer back (`SCHOOL_PAYMENTS_RETURN_URL`). The page takes no parameters: `proxy.ts`
 * drops whatever the provider adds to the address, and what is shown is what the server confirmed. A guardian paying a
 * school invoice and a tutor paying the platform's listing invoice come back here (the tab remembers which, see
 * `lib/payments/return-memory.ts`), so the bar is the one every signed-in page uses, not the family one.
 */
export default function PaymentReturnPage() {
  return (
    <Suspense fallback={<SiteHeader />}>
      <Shell />
    </Suspense>
  );
}

async function Shell() {
  const me = await requireSession();
  return (
    <>
      <AppHeader me={me} />
      <main id="main" className="mx-auto flex w-full max-w-3xl flex-1 flex-col gap-6 px-3 md:px-8 py-6">
        <Heading />
        <PaymentReturn />
      </main>
    </>
  );
}

async function Heading() {
  const t = await getTranslations("family.fees.paymentReturn");
  return <h1 className="text-3xl font-bold">{t("pageTitle")}</h1>;
}
