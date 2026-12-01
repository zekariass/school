import { getTranslations } from "next-intl/server";
import { Suspense } from "react";
import { PerRequest } from "@/components/per-request";
import { Skeleton } from "@/components/ui/skeleton";
import { SignInForm } from "./sign-in-form";

export async function generateMetadata() {
  const t = await getTranslations("auth");
  return { title: t("signIn") };
}

export default function SignInPage() {
  // The form reads `?next=` on the client, which needs a Suspense boundary; it is rendered per request so the script
  // that reveals it carries the CSP nonce (components/per-request.tsx).
  return (
    <Suspense fallback={<Skeleton className="h-80 w-full max-w-md rounded-2xl" />}>
      <PerRequest>
        <SignInForm />
      </PerRequest>
    </Suspense>
  );
}
