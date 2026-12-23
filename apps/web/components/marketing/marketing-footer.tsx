import { useTranslations } from "next-intl";
import { Brand } from "@/components/brand";
import { DocumentLink } from "@/components/document-link";
import { Link } from "@/i18n/navigation";

const linkClass = "block rounded-md py-1 text-callout text-muted-foreground transition-colors hover:text-foreground hover:underline";

/** The public footer: the brand and the same destinations as the landing page, grouped like a site map. */
export function MarketingFooter() {
  const t = useTranslations();
  return (
    <footer className="border-t bg-card">
      <div className="mx-auto grid max-w-6xl gap-8 px-4 py-10 sm:grid-cols-2 lg:grid-cols-[1.4fr_1fr_1fr_1fr]">
        <div className="space-y-3">
          <Brand />
          <p className="max-w-xs text-sm text-muted-foreground">{t("marketing.valueProposition")}</p>
        </div>
        <nav aria-label={t("marketing.footer.product")}>
          <h2 className="mb-2 text-overline text-muted-foreground">{t("marketing.footer.product")}</h2>
          <Link href="/#features" className={linkClass}>
            {t("marketing.features.story.tag")}
          </Link>
          <Link href="/#features" className={linkClass}>
            {t("marketing.features.messages.tag")}
          </Link>
          <Link href="/#features" className={linkClass}>
            {t("marketing.features.calendar.tag")}
          </Link>
          <Link href="/#features" className={linkClass}>
            {t("marketing.features.attendance.tag")}
          </Link>
        </nav>
        <nav aria-label={t("marketing.footer.start")}>
          <h2 className="mb-2 text-overline text-muted-foreground">{t("marketing.footer.start")}</h2>
          <Link href="/sign-in" className={linkClass}>
            {t("auth.signIn")}
          </Link>
          <Link href="/connect" className={linkClass}>
            {t("marketing.hero.parentCodeLink")}
          </Link>
          {/* A whole document load: the camera is allowed on this page's own response, not after a client-side navigation. */}
          <DocumentLink href="/student-code" className={linkClass}>
            {t("marketing.footer.studentCode")}
          </DocumentLink>
        </nav>
        <nav aria-label={t("marketing.footer.service")}>
          <h2 className="mb-2 text-overline text-muted-foreground">{t("marketing.footer.service")}</h2>
          <Link href="/status" className={linkClass}>
            {t("marketing.statusLink")}
          </Link>
        </nav>
      </div>
      <div className="border-t">
        <p className="mx-auto max-w-6xl px-4 py-4 text-xs text-muted-foreground">
          {t("app.name")} · {t("marketing.footer.rights")}
        </p>
      </div>
    </footer>
  );
}
