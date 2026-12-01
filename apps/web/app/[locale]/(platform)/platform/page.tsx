import { ArrowRightIcon, ShieldCheckIcon } from "lucide-react";
import { getTranslations } from "next-intl/server";
import { Suspense } from "react";
import { TestNotificationButton } from "@/components/notifications/test-notification-button";
import { SECTION_ICONS, SECTION_TONES } from "@/components/console/section-icons";
import { PageHeader, pageContainerClass } from "@/components/school/page-header";
import { Skeleton } from "@/components/ui/skeleton";
import { Link } from "@/i18n/navigation";
import { visibleSections } from "@/lib/console/permissions";
import { canSendTestNotification } from "@/lib/notifications/permissions";
import { permissionsOf, requireSession } from "@/lib/server/dal";
import { cn } from "@/lib/utils";

export async function generateMetadata() {
  const t = await getTranslations("platform");
  return { title: t("title") };
}

export default function PlatformHomePage() {
  return (
    <div className={pageContainerClass("wide")}>
      <Header />
      <Suspense fallback={<Skeleton className="h-40 rounded-2xl" />}>
        <Sections />
      </Suspense>
    </div>
  );
}

async function Header() {
  const t = await getTranslations("platform");
  return <PageHeader icon={ShieldCheckIcon} title={t("title")} description={t("body")} />;
}

async function Sections() {
  const me = await requireSession();
  const t = await getTranslations("console");
  const sections = visibleSections(permissionsOf(me));
  return (
    <div className="flex flex-col gap-6">
      <ul className="grid gap-3 sm:grid-cols-2 lg:grid-cols-3">
        {sections.map((section) => {
          const Icon = SECTION_ICONS[section.id];
          return (
            <li key={section.id}>
              <Link
                href={section.href}
                className="group flex h-full items-start gap-4 rounded-3xl border bg-card p-4 shadow-xs transition-all outline-none hover:-translate-y-0.5 hover:border-primary/40 hover:shadow-md focus-visible:ring-[3px] focus-visible:ring-ring/50"
              >
                <span aria-hidden className={cn("grid size-12 shrink-0 place-items-center rounded-2xl transition-transform group-hover:scale-105", SECTION_TONES[section.id])}>
                  <Icon className="size-6" />
                </span>
                <span className="min-w-0 flex-1">
                  <span className="block text-lg font-extrabold">{t(`nav.${section.id}`)}</span>
                  <span className="block text-sm text-muted-foreground">{t(`overview.${section.id}`)}</span>
                </span>
                <ArrowRightIcon aria-hidden className="mt-1 size-4 shrink-0 text-muted-foreground transition-transform group-hover:translate-x-0.5 rtl:rotate-180 rtl:group-hover:-translate-x-0.5" />
              </Link>
            </li>
          );
        })}
      </ul>
      {canSendTestNotification(me) ? <TestNotificationButton /> : null}
    </div>
  );
}
