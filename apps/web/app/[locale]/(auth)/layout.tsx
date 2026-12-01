import { EmergencyLine } from "@/components/auth/emergency-line";
import { SiteHeader } from "@/components/site-header";

export default function AuthLayout({ children }: LayoutProps<"/[locale]">) {
  return (
    <>
      <SiteHeader />
      <main id="main" className="flex flex-1 flex-col items-center justify-center gap-6 px-4 py-10">
        {children}
        {/* A child who is not signed in must be able to see where to get help: the public emergency information. */}
        <EmergencyLine />
      </main>
    </>
  );
}
