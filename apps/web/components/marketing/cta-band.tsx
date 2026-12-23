import { ArrowRightIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { Button } from "@/components/ui/button";
import { Link } from "@/i18n/navigation";

/** The closing call to action. */
export function CtaBand() {
  const t = useTranslations();
  return (
    <section aria-labelledby="cta-title" className="px-4 pb-16 sm:pb-24">
      <div className="mx-auto max-w-4xl rounded-lg bg-primary-soft px-6 py-12 text-center sm:px-12">
        <h2 id="cta-title" className="text-3xl font-extrabold tracking-tight text-balance text-accent-foreground sm:text-4xl">
          {t("marketing.cta.title")}
        </h2>
        <p className="mx-auto mt-3 max-w-xl text-lg text-accent-foreground/80">{t("marketing.cta.body")}</p>
        <div className="mt-8 flex flex-wrap items-center justify-center gap-3">
          <Button asChild size="lg">
            <Link href="/sign-in">
              {t("auth.signIn")}
              <ArrowRightIcon className="rtl:rotate-180" aria-hidden />
            </Link>
          </Button>
          <Button asChild size="lg" variant="outline">
            <Link href="/connect">{t("marketing.hero.parentCodeLink")}</Link>
          </Button>
        </div>
      </div>
    </section>
  );
}
