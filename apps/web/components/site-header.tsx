import { Brand } from "@/components/brand";
import { HeaderControls } from "@/components/header-controls";
import { cn } from "@/lib/utils";

/**
 * The top bar of every page that is not the landing page. `fluid` lets it span the full width (the public form pages, whose
 * brand panel starts at the left edge); `nav` is the person's own navigation (pills): its own scrolling row under the bar on a
 * narrow screen, beside the brand on a wide one, where pills that do not fit go to a second line (never wider than the page).
 */
export function SiteHeader({
  user,
  fluid = false,
  nav,
}: {
  user?: { name: string; detail?: string };
  fluid?: boolean;
  nav?: React.ReactNode;
}) {
  return (
    <header className="sticky top-0 z-20 border-b bg-background/90 backdrop-blur print:hidden">
      <div className={cn("mx-auto flex min-h-16 flex-wrap items-center gap-x-2 gap-y-1 px-3 sm:gap-x-3 sm:px-4", fluid ? "max-w-none sm:px-6" : "max-w-7xl")}>
        <div className="flex h-16 items-center">
          <Brand />
        </div>
        {nav ? <div className="order-last -mx-3 w-[calc(100%+1.5rem)] overflow-x-auto px-3 pb-2 sm:-mx-4 sm:w-[calc(100%+2rem)] sm:px-4 xl:order-none xl:mx-0 xl:ms-4 xl:w-auto xl:min-w-0 xl:flex-1 xl:overflow-visible xl:px-0 xl:py-2.5 xl:[&_ul]:flex-wrap">{nav}</div> : null}
        <div className="ms-auto flex h-16 items-center">
          <HeaderControls user={user} compact={Boolean(nav)} />
        </div>
      </div>
    </header>
  );
}
