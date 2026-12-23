import { getTranslations } from "next-intl/server";
import { Suspense } from "react";
import { PasswordView } from "@/components/account/password-view";
import { SiteHeader } from "@/components/site-header";
import { Skeleton } from "@/components/ui/skeleton";
import { requireSession } from "@/lib/server/dal";

export async function generateMetadata() {
  const t = await getTranslations("account.password");
  return { title: t("title") };
}

/** Set a first password or change the current one. */
export default function PasswordPage() {
  return (
    <Suspense fallback={<SiteHeader />}>
      <Password />
    </Suspense>
  );
}

async function Password() {
  const me = await requireSession();
  return (
    <>
      <SiteHeader user={{ name: me.displayName }} />
      <main id="main" className="mx-auto flex w-full max-w-2xl flex-1 flex-col gap-6 px-3 md:px-8 py-10">
        <Suspense fallback={<Skeleton className="h-64 rounded-2xl" />}>
          <PasswordView hasPassword={me.hasPassword} />
        </Suspense>
      </main>
    </>
  );
}
