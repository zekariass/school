import { MarketingFooter } from "@/components/marketing/marketing-footer";
import { MarketingHeader } from "@/components/marketing/marketing-header";

/** Public pages: the landing page runs full width, a page that wants a narrow column brings its own container. */
export default function MarketingLayout({ children }: LayoutProps<"/[locale]">) {
  return (
    <>
      <MarketingHeader />
      <main id="main" className="flex w-full flex-1 flex-col">
        {children}
      </main>
      <MarketingFooter />
    </>
  );
}
