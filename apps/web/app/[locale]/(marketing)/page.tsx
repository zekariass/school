import { Audience } from "@/components/marketing/audience";
import { CtaBand } from "@/components/marketing/cta-band";
import { Features } from "@/components/marketing/features";
import { Hero } from "@/components/marketing/hero";
import { SafetyBand } from "@/components/marketing/safety-band";
import { TrustStrip } from "@/components/marketing/trust-strip";

/** The public landing page. Every section is static content from the message catalogs; nothing here reads a session. */
export default function LandingPage() {
  return (
    <>
      <Hero />
      <TrustStrip />
      <Features />
      <Audience />
      <SafetyBand />
      <CtaBand />
    </>
  );
}
