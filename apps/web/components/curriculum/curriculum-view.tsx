"use client";

import { FilePlusIcon, LandmarkIcon, PencilIcon, PlusIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { useFormatDate } from "@/components/calendar-preference";
import { useCan } from "@/components/console/console-context";
import { SECTION_ICONS } from "@/components/console/section-icons";
import { EmptyNotice, ErrorNotice, LoadMore, LoadingRows } from "@/components/console/states";
import { ChipGroup } from "@/components/moderation/chips";
import { NothingHere } from "@/components/moderation/nothing-here";
import { SelectField } from "@/components/school/fields";
import { PageHeader, pageContainerClass } from "@/components/school/page-header";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Link, useRouter } from "@/i18n/navigation";
import { errorMessage } from "@/lib/console/errors";
import { P } from "@/lib/console/permissions";
import { VERSION_STATUSES, type EducationSystemDetail, type PlatformVersion } from "@/lib/curriculum/types";
import { SystemDialog } from "./system-dialog";
import { usePlatformVersions, useSystems } from "./use-curriculum";
import { CreateVersionDialog } from "./version-dialogs";
import { VersionStatusBadge } from "./version-view";

/**
 * `/platform/curriculum`: the education systems (reference data) and their versions, each with the counts of its content.
 * A version opens its own page (the address holds its id only). Platform administrators only; nothing here is personal data.
 */
export function CurriculumView() {
  const t = useTranslations("console.curriculum");
  const can = useCan(P.curriculumManage);
  const router = useRouter();
  const systems = useSystems();
  const [systemFilter, setSystemFilter] = useState("");
  const [statusFilter, setStatusFilter] = useState("");
  const [dialog, setDialog] = useState<{ kind: "system"; system?: EducationSystemDetail } | { kind: "version" } | null>(null);
  const versions = usePlatformVersions({ educationSystemId: systemFilter, status: statusFilter });

  if (!can) return <NothingHere homeHref="/platform" />;

  return (
    <div className={pageContainerClass("wide")} data-testid="curriculum-page">
      <PageHeader
        icon={SECTION_ICONS.curriculum}
        title={t("title")}
        description={t("subtitle")}
        actions={
          <>
            <Button type="button" variant="outline" onClick={() => setDialog({ kind: "system" })} data-testid="curriculum-new-system">
              <LandmarkIcon aria-hidden />
              {t("newSystem")}
            </Button>
            <Button type="button" onClick={() => setDialog({ kind: "version" })} disabled={systems.items.length === 0} data-testid="curriculum-new-version">
              <FilePlusIcon aria-hidden />
              {t("newVersion")}
            </Button>
          </>
        }
      />

      <section aria-labelledby="cur-systems" className="flex flex-col gap-3">
        <h2 id="cur-systems" className="text-lg font-bold">
          {t("systems")}
        </h2>
        {systems.query.isPending ? <LoadingRows rows={2} /> : null}
        {systems.query.isError ? <ErrorNotice message={errorMessage(systems.query.error, t("loadFailed"))} onRetry={() => void systems.query.refetch()} /> : null}
        {systems.query.isSuccess && systems.items.length === 0 ? (
          <EmptyNotice
            icon={LandmarkIcon}
            action={
              <Button type="button" onClick={() => setDialog({ kind: "system" })}>
                <PlusIcon aria-hidden />
                {t("newSystem")}
              </Button>
            }
          >
            {t("noSystems")}
          </EmptyNotice>
        ) : null}
        <ul className="grid gap-2 sm:grid-cols-2" data-testid="curriculum-systems">
          {systems.items.map((system) => (
            <li key={system.id} className="flex items-start gap-3 rounded-2xl border bg-card p-3" data-testid="curriculum-system">
              <span className="min-w-0 flex-1">
                <span className="block font-semibold">{system.name}</span>
                <span className="mt-1 flex flex-wrap items-center gap-2 text-sm text-muted-foreground">
                  <span className="font-mono text-xs">{system.code}</span>
                  <span>{system.countryCode ?? t("international")}</span>
                  <span>{t("versionCount", { count: system.versionCount })}</span>
                  {system.active ? null : <Badge variant="outline">{t("inactive")}</Badge>}
                </span>
              </span>
              <Button type="button" variant="ghost" size="icon" className="size-11" aria-label={t("editSystem", { name: system.name })} onClick={() => setDialog({ kind: "system", system })}>
                <PencilIcon aria-hidden />
              </Button>
            </li>
          ))}
        </ul>
        <LoadMore hasMore={!!systems.query.hasNextPage} loading={systems.query.isFetchingNextPage} onClick={() => void systems.query.fetchNextPage()} />
      </section>

      <section aria-labelledby="cur-versions" className="flex flex-col gap-3">
        <h2 id="cur-versions" className="text-lg font-bold">
          {t("versions")}
        </h2>
        <div className="grid gap-3 rounded-2xl border bg-card p-3 sm:grid-cols-2">
          <SelectField
            label={t("filters.system")}
            value={systemFilter}
            onChange={setSystemFilter}
            noneLabel={t("filters.allSystems")}
            options={systems.items.map((s) => ({ value: s.id, label: s.name }))}
          />
          <ChipGroup
            label={t("filters.status")}
            testId="curriculum-filter-status"
            value={statusFilter}
            options={[{ value: "", label: t("filters.allStatuses") }, ...VERSION_STATUSES.map((value) => ({ value, label: t(`versionStatus.${value}`) }))]}
            onChange={setStatusFilter}
          />
        </div>
        {versions.query.isPending ? <LoadingRows rows={3} /> : null}
        {versions.query.isError ? <ErrorNotice message={errorMessage(versions.query.error, t("loadFailed"))} onRetry={() => void versions.query.refetch()} /> : null}
        {versions.query.isSuccess && versions.items.length === 0 ? <EmptyNotice icon={FilePlusIcon}>{t("noVersions")}</EmptyNotice> : null}
        <ul className="flex flex-col gap-2" data-testid="curriculum-versions">
          {versions.items.map((version) => (
            <VersionRow key={version.id} version={version} />
          ))}
        </ul>
        <LoadMore hasMore={!!versions.query.hasNextPage} loading={versions.query.isFetchingNextPage} onClick={() => void versions.query.fetchNextPage()} />
      </section>

      {dialog?.kind === "system" ? <SystemDialog system={dialog.system} onClose={() => setDialog(null)} /> : null}
      {dialog?.kind === "version" ? (
        <CreateVersionDialog
          systems={systems.items}
          initialSystemId={systemFilter || undefined}
          onCreated={(id) => router.push(`/platform/curriculum/versions/${id}`)}
          onClose={() => setDialog(null)}
        />
      ) : null}
    </div>
  );
}

function VersionRow({ version }: { version: PlatformVersion }) {
  const t = useTranslations("console.curriculum");
  const formatDate = useFormatDate();
  return (
    <li data-testid="curriculum-version-row" data-status={version.status}>
      <Link href={`/platform/curriculum/versions/${version.id}`} className="flex flex-wrap items-center gap-3 rounded-2xl border bg-card p-3 hover:bg-accent/40">
        <div className="min-w-0 flex-1">
          <p className="font-semibold">{version.name}</p>
          <p className="mt-1 flex flex-wrap items-center gap-2 text-sm text-muted-foreground">
            <VersionStatusBadge status={version.status} />
            <span>{version.educationSystem.name}</span>
            <span className="font-mono text-xs">{version.versionLabel}</span>
            <span>{version.effectiveTo ? t("window", { from: formatDate(version.effectiveFrom), to: formatDate(version.effectiveTo) }) : t("windowOpen", { from: formatDate(version.effectiveFrom) })}</span>
          </p>
        </div>
        <p className="text-sm text-muted-foreground">{t("counts", { levels: version.levelCount, subjects: version.subjectCount, objectives: version.objectiveCount })}</p>
      </Link>
    </li>
  );
}
