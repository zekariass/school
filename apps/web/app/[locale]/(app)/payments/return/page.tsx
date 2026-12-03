import { getTranslations } from "next-intl/server";
import { FamilyShell } from "@/components/family/family-shell";
import { PaymentReturn } from "@/components/fees/payment-return";

export async function generateMetadata() {
  const t = await getTranslations("family.fees.paymentReturn");
  return { title: t("pageTitle") };
}

/**
 * Where a payment provider sends the payer back (`SCHOOL_PAYMENTS_RETURN_URL`). The page takes no parameters: `proxy.ts`
 * drops whatever the provider adds to the address, and what is shown is what the server confirmed.
 */
export default function PaymentReturnPage() {
  return (
    <FamilyShell>
      <Heading />
      <PaymentReturn />
    </FamilyShell>
  );
}

async function Heading() {
  const t = await getTranslations("family.fees.paymentReturn");
  return <h1 className="text-3xl font-bold">{t("pageTitle")}</h1>;
}
