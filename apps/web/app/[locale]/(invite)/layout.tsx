import { Suspense } from "react";
import { AuthStage } from "@/components/auth/auth-stage";
import { PerRequest } from "@/components/per-request";
import { SiteHeader } from "@/components/site-header";

/**
 * Public pages that carry a secret in the URL (the invitation link). Like the sign-in layout, but the
 * header is read inside Suspense: it uses the pathname, which here is runtime data (`[token]` is not
 * known at build time), and always per request (so the script that reveals it carries the CSP nonce).
 */
export default function InviteLayout({ children }: LayoutProps<"/[locale]">) {
  return (
    <>
      <Suspense fallback={<div className="h-16 border-b" aria-hidden />}>
        <PerRequest>
          <SiteHeader fluid />
        </PerRequest>
      </Suspense>
      <AuthStage>{children}</AuthStage>
    </>
  );
}
