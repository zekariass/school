"use client";

import { useQuery } from "@tanstack/react-query";
import { CopyIcon, LayoutGridIcon, PlusIcon, Trash2Icon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { useFormatDate } from "@/components/calendar-preference";
import { EmptyNotice, ErrorNotice, LoadingRows } from "@/components/console/states";
import { useSchool } from "@/components/school/school-context";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card, CardContent } from "@/components/ui/card";
import { Link, useRouter } from "@/i18n/navigation";
import { errorMessage } from "@/lib/console/errors";
import { fetchYears, sk } from "@/lib/school/queries";
import { fetchSchedules, fetchVersions, TIMETABLE_GC_MS, tk, type Version } from "@/lib/timetable/queries";
import { groupVersions } from "@/lib/timetable/versions";
import { CopyVersionDialog, DeleteVersionDialog, NewVersionDialog } from "./version-dialogs";

export const versionPath = (slug: string, versionId: string) => `/s/${encodeURIComponent(slug)}/timetable/versions/${versionId}`;

/** The school's timetable versions by academic year: open one to build it, copy one to change it, delete a draft. */
export function VersionsView() {
  const t = useTranslations("school.timetable.versions");
  const { school } = useSchool();
  const router = useRouter();
  const format = useFormatDate();
  const versions = useQuery({ queryKey: tk.versions(school.id), queryFn: () => fetchVersions(school.id), gcTime: TIMETABLE_GC_MS });
  const years = useQuery({ queryKey: sk.years(school.id), queryFn: () => fetchYears(school.id), gcTime: TIMETABLE_GC_MS });
  const schedules = useQuery({ queryKey: tk.schedules(school.id), queryFn: () => fetchSchedules(school.id), gcTime: TIMETABLE_GC_MS });
  const [creating, setCreating] = useState(false);
  const [copying, setCopying] = useState<Version | null>(null);
  const [deleting, setDeleting] = useState<Version | null>(null);

  const open = (version: Version) => router.push(versionPath(school.slug, version.id));
  const groups = versions.data && years.data ? groupVersions(versions.data, years.data) : [];

  return (
    <div className="flex flex-col gap-4">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <p className="text-muted-foreground">{t("intro")}</p>
        <Button onClick={() => setCreating(true)} disabled={!years.data || !schedules.data}>
          <PlusIcon className="size-4" aria-hidden />
          {t("new")}
        </Button>
      </div>
      {versions.isPending || years.isPending ? (
        <LoadingRows rows={3} />
      ) : versions.isError || years.isError ? (
        <ErrorNotice
          message={errorMessage(versions.error ?? years.error, t("loadFailed"))}
          onRetry={() => {
            void versions.refetch();
            void years.refetch();
          }}
        />
      ) : versions.data.length === 0 ? (
        <EmptyNotice icon={LayoutGridIcon} action={<Button onClick={() => setCreating(true)}>{t("new")}</Button>}>
          {t("empty")}
        </EmptyNotice>
      ) : (
        groups.map((group) => (
          <section key={group.yearId} aria-labelledby={`year-${group.yearId}`} className="flex flex-col gap-2">
            <h3 id={`year-${group.yearId}`} className="text-lg font-bold">
              {group.yearName ?? t("unknownYear")}
            </h3>
            <ul className="flex flex-col gap-2">
              {group.versions.map((version) => (
                <li key={version.id}>
                  <Card className="shadow-none">
                    <CardContent className="flex flex-wrap items-center justify-between gap-3">
                      <div className="min-w-0">
                        <p className="flex flex-wrap items-center gap-2">
                          <Link href={versionPath(school.slug, version.id)} className="min-h-6 truncate text-base font-bold text-primary hover:underline">
                            {version.name}
                          </Link>
                          <Badge variant={version.status === "PUBLISHED" ? "default" : "outline"}>{t(`status.${version.status}`)}</Badge>
                        </p>
                        <p className="text-sm text-muted-foreground">
                          {t("lessons", { count: version.entryCount })}
                          {version.effectiveFrom ? ` · ${t("effective", { from: format(version.effectiveFrom), to: version.effectiveTo ? format(version.effectiveTo) : "…" })}` : ""}
                        </p>
                      </div>
                      <div className="flex flex-wrap items-center gap-2">
                        <Button size="sm" variant="outline" onClick={() => open(version)}>
                          {version.status === "DRAFT" ? t("build") : t("view")}
                        </Button>
                        <Button size="sm" variant="outline" onClick={() => setCopying(version)}>
                          <CopyIcon className="size-4" aria-hidden />
                          {t("copy")}
                        </Button>
                        {version.status === "DRAFT" ? (
                          <Button size="icon-sm" variant="ghost" aria-label={t("deleteLabel", { name: version.name })} onClick={() => setDeleting(version)}>
                            <Trash2Icon className="size-4" aria-hidden />
                          </Button>
                        ) : null}
                      </div>
                    </CardContent>
                  </Card>
                </li>
              ))}
            </ul>
          </section>
        ))
      )}
      {creating && years.data && schedules.data ? (
        <NewVersionDialog
          years={years.data}
          schedules={schedules.data}
          onCreated={(version) => {
            setCreating(false);
            open(version);
          }}
          onClose={() => setCreating(false)}
        />
      ) : null}
      {copying ? (
        <CopyVersionDialog
          version={copying}
          onCopied={(copy) => {
            setCopying(null);
            open(copy);
          }}
          onClose={() => setCopying(null)}
        />
      ) : null}
      {deleting ? <DeleteVersionDialog version={deleting} onDeleted={() => setDeleting(null)} onClose={() => setDeleting(null)} /> : null}
    </div>
  );
}
