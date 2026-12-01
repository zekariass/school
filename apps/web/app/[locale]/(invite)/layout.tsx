import { Suspense } from "react";
import { AuthStage } from "@/components/auth/auth-stage";
import { SiteHeader } from "@/components/site-header";

/**
 * Public pages that carry a secret in the URL (the invitation link). Like the sign-in layout, but the
 * header is read inside Suspense: it uses the pathname, which here is runtime data (`[token]` is not
 * known at build time).
 */
export default function InviteLayout({ children }: LayoutProps<"/[locale]">) {
  return (
    <>
      <Suspense fallback={<div className="h-16 border-b" aria-hidden />}>
        <SiteHeader fluid />
      </Suspense>
      <AuthStage>{children}</AuthStage>
    </>
  );
}
