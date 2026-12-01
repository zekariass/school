import { useTranslations } from "next-intl";
import { Brand } from "@/components/brand";
import { HeaderControls } from "@/components/header-controls";
import { Button } from "@/components/ui/button";
import { Link } from "@/i18n/navigation";

/** The public top bar: the brand, anchors to the sections of the landing page, the shared controls and the sign-in button. */
export function MarketingHeader() {
  const t = useTranslations();
  const anchors = [
    { href: "/#features", label: t("marketing.nav.features") },
    { href: "/#roles", label: t("marketing.nav.roles") },
    { href: "/#safety", label: t("marketing.nav.safety") },
  ];
  return (
    <header className="sticky top-0 z-30 border-b bg-background/85 backdrop-blur supports-[backdrop-filter]:bg-background/70">
      <div className="mx-auto flex h-16 max-w-6xl items-center gap-2 px-3 sm:gap-3 sm:px-4">
        <Brand />
        <nav aria-label={t("marketing.nav.label")} className="ms-4 hidden items-center gap-1 md:flex">
          {anchors.map((anchor) => (
            <Link
              key={anchor.href}
              href={anchor.href}
              className="rounded-xl px-3 py-2 text-sm font-semibold text-muted-foreground transition-colors hover:bg-accent hover:text-accent-foreground"
            >
              {anchor.label}
            </Link>
          ))}
        </nav>
        <div className="ms-auto flex items-center gap-1">
          <HeaderControls />
          <Button asChild size="sm" className="ms-1">
            <Link href="/sign-in">{t("auth.signIn")}</Link>
          </Button>
        </div>
      </div>
    </header>
  );
}
