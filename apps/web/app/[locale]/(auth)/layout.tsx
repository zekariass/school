import { AuthStage } from "@/components/auth/auth-stage";
import { EmergencyLine } from "@/components/auth/emergency-line";
import { SiteHeader } from "@/components/site-header";

export default function AuthLayout({ children }: LayoutProps<"/[locale]">) {
  return (
    <>
      <SiteHeader fluid />
      <AuthStage>
        {children}
        {/* A child who is not signed in must be able to see where to get help: the public emergency information. */}
        <EmergencyLine />
      </AuthStage>
    </>
  );
}
