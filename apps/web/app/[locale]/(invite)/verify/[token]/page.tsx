import type { Metadata } from "next";
import { headers } from "next/headers";
import { getTranslations } from "next-intl/server";
import { Suspense } from "react";
import { Skeleton } from "@/components/ui/skeleton";
import { VerificationResult } from "@/components/verify/verification-result";
import { getApiOrigin } from "@/lib/server/env";
import { verifyDocument } from "@/lib/server/verify-document";

/** Takes nothing from the address: the token must not reach the title or any other metadata. */
export async function generateMetadata(): Promise<Metadata> {
  const t = await getTranslations("verifyDocument");
  return {
    title: t("title"),
    robots: { index: false, follow: false },
    referrer: "no-referrer",
  };
}

/**
 * Public page the QR code of a report card or transcript opens (`{verify-base-url}/{language}/verify/{token}` on the API
 * side). The web server asks the API; the browser only receives the answer. `params` is read inside Suspense
 * (cacheComponents).
 */
export default function VerifyDocumentPage({ params }: PageProps<"/[locale]/verify/[token]">) {
  return (
    <Suspense fallback={<Skeleton className="h-80 w-full max-w-md rounded-2xl" />}>
      <Check params={params} />
    </Suspense>
  );
}

async function Check({ params }: { params: PageProps<"/[locale]/verify/[token]">["params"] }) {
  const { locale, token } = await params;
  // Reading the request headers first also keeps this out of every prerender.
  const incoming = await headers();
  const outcome = await verifyDocument(token, { apiOrigin: getApiOrigin(), locale, headers: incoming });
  return <VerificationResult outcome={outcome} />;
}
