import { AuthStage } from "@/components/auth/auth-stage";
import { SiteHeader } from "@/components/site-header";

export default function AuthLayout({ children }: LayoutProps<"/[locale]">) {
  return (
    <>
      <SiteHeader fluid />
      <AuthStage>{children}</AuthStage>
    </>
  );
}
