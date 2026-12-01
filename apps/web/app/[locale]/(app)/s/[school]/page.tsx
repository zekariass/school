import { getTranslations } from "next-intl/server";
import { Suspense } from "react";
import { DashboardView } from "@/components/school/dashboard-view";
import { Skeleton } from "@/components/ui/skeleton";
import { roleNamesForSchool } from "@/lib/roles";
import { getWorkspaceSchool, requireSession } from "@/lib/server/dal";
import { pageContainerClass } from "@/components/school/page-header";

export async function generateMetadata() {
  const t = await getTranslations("nav");
  return { title: t("dashboard") };
}

export default function SchoolDashboardPage({ params }: PageProps<"/[locale]/s/[school]">) {
  // `school` is runtime data, so the greeting streams in behind a skeleton
  // while the rest of the dashboard loads its numbers in the browser.
  return (
    <div className={pageContainerClass("wide")}>
      <Suspense fallback={<Skeleton className="h-36 rounded-3xl" />}>
        <Welcome params={params} />
      </Suspense>
      <DashboardView />
    </div>
  );
}

async function Welcome({ params }: { params: PageProps<"/[locale]/s/[school]">["params"] }) {
  const { school: slug } = await params;
  const t = await getTranslations("dashboard");
  // Both are memoized per request: the layout already asked for them.
  const [me, school] = await Promise.all([requireSession(), getWorkspaceSchool(slug)]);
  const roles = roleNamesForSchool(me.roleAssignments, school.slug);
  const name = me.givenName ?? me.displayName;
  return (
    <section className="relative isolate overflow-hidden rounded-3xl bg-primary px-6 py-7 text-primary-foreground sm:px-8">
      <span aria-hidden className="pointer-events-none absolute -end-10 -top-16 -z-10 size-52 rounded-full bg-current opacity-10" />
      <span aria-hidden className="pointer-events-none absolute -bottom-20 end-44 -z-10 size-40 rounded-full bg-current opacity-10" />
      <span aria-hidden className="pointer-events-none absolute end-1/3 top-6 -z-10 size-5 rounded-full bg-current opacity-20" />
      <h1 className="text-2xl font-extrabold sm:text-3xl">{t("welcomeBack", { name })}</h1>
      <p className="mt-1 text-base opacity-90">{t("welcomeBody", { school: school.name })}</p>
      {roles.length ? (
        <ul className="mt-4 flex flex-wrap gap-2" aria-label={t("yourRole", { roles: roles.join(", ") })}>
          {roles.map((r) => (
            <li key={r} className="rounded-full bg-primary-foreground/20 px-3 py-1 text-sm font-semibold">
              {r}
            </li>
          ))}
        </ul>
      ) : null}
    </section>
  );
}
