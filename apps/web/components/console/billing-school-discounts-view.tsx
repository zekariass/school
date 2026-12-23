"use client";

import { useQuery } from "@tanstack/react-query";
import { ArrowLeftIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { NothingHere } from "@/components/moderation/nothing-here";
import { PageHeader, pageContainerClass } from "@/components/school/page-header";
import { Link } from "@/i18n/navigation";
import { P } from "@/lib/console/permissions";
import { fetchSchool, queryKeys } from "@/lib/console/queries";
import { SchoolDiscounts } from "./billing-school-discounts";
import { useCan } from "./console-context";
import { SECTION_ICONS } from "./section-icons";

/**
 * `/platform/billing/schools/{schoolId}`: the discounts of one school (M31), reached from the school's page. The id in the path
 * is the only thing in the address (a school's id, never a name); the school's name is read for the title and is never kept in the
 * document title. It shows the same list, add and revoke controls as the Discounts tab of the billing page. The API checks every
 * call again.
 */
export function SchoolDiscountsView({ schoolId }: { schoolId: string }) {
  const t = useTranslations("console.schoolBilling.discounts");
  const tc = useTranslations("console");
  const canBilling = useCan(P.billingManage);
  const school = useQuery({ queryKey: queryKeys.school(schoolId), queryFn: () => fetchSchool(schoolId), enabled: canBilling });
  if (!canBilling) return <NothingHere homeHref="/platform" />;
  return (
    <div className={pageContainerClass("wide")}>
      <Link href={`/platform/schools/${schoolId}`} className="inline-flex min-h-11 w-fit items-center gap-2 text-sm font-semibold text-muted-foreground hover:text-foreground">
        <ArrowLeftIcon className="size-4 rtl:rotate-180" aria-hidden />
        {t("backToSchool")}
      </Link>
      <PageHeader icon={SECTION_ICONS.billing} title={t("pageTitle", { school: school.data?.name ?? tc("schools.thisSchool") })} description={t("pageIntro")} />
      <SchoolDiscounts schoolId={schoolId} />
    </div>
  );
}
