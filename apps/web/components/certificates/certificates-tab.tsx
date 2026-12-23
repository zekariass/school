"use client";

import { useQuery } from "@tanstack/react-query";
import { AwardIcon, ShieldCheckIcon, UsersIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { EmptyNotice, LoadingRows } from "@/components/console/states";
import { useSchool } from "@/components/school/school-context";
import { Button } from "@/components/ui/button";
import { Link } from "@/i18n/navigation";
import { settingsPath } from "@/lib/certificates/paths";
import { ck, CERT_GC_MS, FAMILIES_SETTING_KEY } from "@/lib/certificates/queries";
import { hasProblemCode } from "@/lib/console/errors";
import { fetchConfiguration } from "@/lib/school/queries";
import { SP } from "@/lib/school/access";
import { ArtPanel } from "./art-panel";
import { TemplatesPanel } from "./templates-panel";
import { useTemplates } from "./use-certificates";

/**
 * The "Certificates" tab of the points page: templates, the picture library and whether students and guardians may print
 * (a school setting, off until the school allows it). Only people with `school.points.manage` get the tab; the API decides
 * again on every call, and a school without the feature gets one notice instead of the panels.
 */
export function CertificatesTab() {
  const t = useTranslations("school.certificates.admin");
  const { permissions } = useSchool();
  const templates = useTemplates();
  if (!permissions.has(SP.pointsManage)) return null;

  if (templates.isError && hasProblemCode(templates.error, "certificate.feature_disabled")) {
    return <EmptyNotice icon={AwardIcon}>{t("featureOff")}</EmptyNotice>;
  }
  if (templates.isPending) return <LoadingRows rows={3} />;

  return (
    <div className="flex flex-col gap-8" data-testid="certificates-tab">
      <div className="flex flex-col gap-1">
        <p className="text-muted-foreground">{t("intro")}</p>
      </div>
      <FamiliesNote />
      <TemplatesPanel />
      <ArtPanel />
    </div>
  );
}

/** Whether students and guardians may print: read from the school's setting where the caller may read it, with a link to it. */
function FamiliesNote() {
  const t = useTranslations("school.certificates.admin.families");
  const { school, permissions } = useSchool();
  const configuration = useQuery({
    queryKey: ck.familiesSetting(school.id),
    queryFn: () => fetchConfiguration(school.id),
    gcTime: CERT_GC_MS,
    staleTime: 60_000,
    retry: false,
    select: (data) => data.settings.find((s) => s.key === FAMILIES_SETTING_KEY)?.value,
  });
  const known = configuration.isSuccess && typeof configuration.data === "boolean";
  const on = known && configuration.data === true;
  return (
    <div className="flex flex-wrap items-center gap-3 rounded-2xl border bg-card p-4" data-testid="certificates-families">
      <span aria-hidden className="grid size-10 shrink-0 place-items-center rounded-xl bg-accent text-accent-foreground">
        {on ? <UsersIcon className="size-5 text-primary" /> : <ShieldCheckIcon className="size-5 text-primary" />}
      </span>
      <p className="min-w-0 flex-1 font-medium" role="status">
        {known ? (on ? t("on") : t("off")) : t("unknown")}
      </p>
      {permissions.has(SP.settings) ? (
        <Button asChild variant="outline">
          <Link href={settingsPath(school.slug)}>{t("link")}</Link>
        </Button>
      ) : null}
    </div>
  );
}
