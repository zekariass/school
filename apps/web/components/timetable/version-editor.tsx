"use client";

import { useQuery } from "@tanstack/react-query";
import { ArrowLeftIcon, CalendarCheckIcon, CopyIcon, LayoutGridIcon, PencilIcon, Trash2Icon, WandSparklesIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { useFormatDate } from "@/components/calendar-preference";
import { EmptyNotice, ErrorNotice, LoadingRows } from "@/components/console/states";
import { pageContainerClass, PageHeader } from "@/components/school/page-header";
import { useSchool } from "@/components/school/school-context";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs";
import { Link, useRouter } from "@/i18n/navigation";
import { errorMessage } from "@/lib/console/errors";
import { fetchYears, sk } from "@/lib/school/queries";
import { summarizeCoverage } from "@/lib/timetable/coverage";
import { fetchCoverage, fetchEntries, fetchSchedules, fetchVersion, TIMETABLE_GC_MS, tk } from "@/lib/timetable/queries";
import { isDraft } from "@/lib/timetable/versions";
import { CoverageView } from "./coverage-view";
import { GenerateDialog } from "./generate-dialog";
import { GenerationPanel } from "./generation-panel";
import { GridEditor } from "./grid-editor";
import { TimetableGate } from "./timetable-gate";
import { useLookups, useToday } from "./use-timetable";
import { CopyVersionDialog, DeleteVersionDialog, PublishDialog, RenameVersionDialog } from "./version-dialogs";
import { versionPath } from "./versions-view";
import { Notice } from "@/components/ui/notice";

/** The page of one version: its grid (editable while it is a DRAFT), its coverage, and publishing. */
export function VersionEditor({ versionId }: { versionId: string }) {
  return (
    <TimetableGate manageOnly>
      {(caps) => <Editor versionId={versionId} timeZone={caps.timeZone} generatorEnabled={caps.generatorEnabled} />}
    </TimetableGate>
  );
}

function Editor({ versionId, timeZone, generatorEnabled }: { versionId: string; timeZone: string; generatorEnabled: boolean }) {
  const t = useTranslations("school.timetable.editor");
  const tn = useTranslations("nav");
  const { school } = useSchool();
  const router = useRouter();
  const format = useFormatDate();
  const today = useToday(timeZone);
  const { lookups, names, pending: lookupsPending, failed: lookupsFailed, refetch: refetchLookups } = useLookups(true);
  const version = useQuery({ queryKey: tk.version(school.id, versionId), queryFn: () => fetchVersion(school.id, versionId), gcTime: TIMETABLE_GC_MS });
  const schedules = useQuery({ queryKey: tk.schedules(school.id), queryFn: () => fetchSchedules(school.id), gcTime: TIMETABLE_GC_MS });
  const entries = useQuery({ queryKey: tk.entries(school.id, versionId), queryFn: () => fetchEntries(school.id, versionId), gcTime: TIMETABLE_GC_MS });
  const coverage = useQuery({ queryKey: tk.coverage(school.id, versionId), queryFn: () => fetchCoverage(school.id, versionId), gcTime: TIMETABLE_GC_MS });
  const years = useQuery({ queryKey: sk.years(school.id), queryFn: () => fetchYears(school.id), gcTime: TIMETABLE_GC_MS });
  const [dialog, setDialog] = useState<"rename" | "copy" | "delete" | "publish" | "generate" | null>(null);
  const [tab, setTab] = useState("grid");

  const back = (
    <Link href={`/s/${encodeURIComponent(school.slug)}/timetable`} className="inline-flex min-h-11 items-center gap-2 self-start text-sm font-semibold text-brand hover:underline">
      <ArrowLeftIcon className="size-4 rtl:rotate-180" aria-hidden />
      {t("back")}
    </Link>
  );

  if (version.isPending) return <div className={pageContainerClass("wide")}>{back}<LoadingRows rows={4} /></div>;
  if (version.isError) {
    return (
      <div className={pageContainerClass("wide")}>
        {back}
        <ErrorNotice message={errorMessage(version.error, t("loadFailed"))} onRetry={() => void version.refetch()} />
      </div>
    );
  }
  const v = version.data;
  const draft = isDraft(v);
  const periods = schedules.data?.find((s) => s.id === v.bellScheduleId)?.periods;
  const year = years.data?.find((y) => y.id === v.academicYearId);
  const incomplete = coverage.data ? summarizeCoverage(coverage.data).incomplete : null;

  return (
    <div className={pageContainerClass("wide")}>
      {back}
      <PageHeader
        icon={LayoutGridIcon}
        title={v.name}
        description={
          v.effectiveFrom
            ? t("effective", { from: format(v.effectiveFrom), to: v.effectiveTo ? format(v.effectiveTo) : "…" })
            : (year?.name ?? tn("timetable"))
        }
        actions={
          <>
            <Badge variant={v.status === "PUBLISHED" ? "success" : "outline"}>{t(`status.${v.status}`)}</Badge>
            {draft ? (
              <Button variant="outline" onClick={() => setDialog("rename")}>
                <PencilIcon className="size-4" aria-hidden />
                {t("rename")}
              </Button>
            ) : null}
            <Button variant="outline" onClick={() => setDialog("copy")}>
              <CopyIcon className="size-4" aria-hidden />
              {t("copy")}
            </Button>
            {draft ? (
              <Button variant="outline" onClick={() => setDialog("delete")}>
                <Trash2Icon className="size-4" aria-hidden />
                {t("delete")}
              </Button>
            ) : null}
            {draft && generatorEnabled ? (
              <Button variant="outline" onClick={() => setDialog("generate")}>
                <WandSparklesIcon className="size-4" aria-hidden />
                {t("generate")}
              </Button>
            ) : null}
            {draft ? (
              <Button onClick={() => setDialog("publish")} disabled={v.entryCount === 0}>
                <CalendarCheckIcon className="size-4" aria-hidden />
                {t("publish")}
              </Button>
            ) : null}
          </>
        }
      />
      {!draft ? (
        <Notice tone="neutral" role="status">
          {t("notDraft")}
        </Notice>
      ) : v.entryCount === 0 ? (
        <Notice tone="neutral" role="status">
          {t("emptyDraft")}
        </Notice>
      ) : null}

      <Tabs value={tab} onValueChange={setTab}>
        <TabsList className="w-full justify-start overflow-x-auto group-data-[orientation=horizontal]/tabs:h-11">
          <TabsTrigger value="grid" className="min-h-10 flex-none px-4">
            {t("tabs.grid")}
          </TabsTrigger>
          <TabsTrigger value="coverage" className="min-h-10 flex-none px-4">
            {t("tabs.coverage")}
            {incomplete !== null && incomplete > 0 ? <span className="ms-2 text-xs text-muted-foreground">({incomplete})</span> : null}
          </TabsTrigger>
          {generatorEnabled ? (
            <TabsTrigger value="generation" className="min-h-10 flex-none px-4">
              {t("tabs.generation")}
            </TabsTrigger>
          ) : null}
        </TabsList>
        <TabsContent value="grid" className="pt-4">
          {schedules.isPending || entries.isPending || lookupsPending ? (
            <LoadingRows rows={5} />
          ) : schedules.isError || entries.isError || lookupsFailed || !periods ? (
            <ErrorNotice
              message={errorMessage(entries.error ?? schedules.error, t("loadFailed"))}
              onRetry={() => {
                void entries.refetch();
                void schedules.refetch();
                refetchLookups();
              }}
            />
          ) : periods.length === 0 ? (
            <EmptyNotice>{t("noPeriods")}</EmptyNotice>
          ) : (
            <GridEditor version={v} periods={periods} entries={entries.data} lookups={lookups} names={names} editable={draft} lockable={generatorEnabled} />
          )}
        </TabsContent>
        <TabsContent value="coverage" className="pt-4">
          <CoverageView rows={coverage.data} pending={coverage.isPending} error={coverage.error} onRetry={() => void coverage.refetch()} />
        </TabsContent>
        {generatorEnabled ? (
          <TabsContent value="generation" className="pt-4">
            <GenerationPanel version={v} draft={draft} onGenerate={() => setDialog("generate")} />
          </TabsContent>
        ) : null}
      </Tabs>

      {dialog === "generate" ? (
        <GenerateDialog
          version={v}
          onStarted={() => {
            setDialog(null);
            setTab("generation");
          }}
          onClose={() => setDialog(null)}
        />
      ) : null}
      {dialog === "rename" ? <RenameVersionDialog version={v} onClose={() => setDialog(null)} /> : null}
      {dialog === "copy" ? (
        <CopyVersionDialog
          version={v}
          onCopied={(copy) => {
            setDialog(null);
            router.push(versionPath(school.slug, copy.id));
          }}
          onClose={() => setDialog(null)}
        />
      ) : null}
      {dialog === "delete" ? (
        <DeleteVersionDialog
          version={v}
          onDeleted={() => {
            setDialog(null);
            router.push(`/s/${encodeURIComponent(school.slug)}/timetable`);
          }}
          onClose={() => setDialog(null)}
        />
      ) : null}
      {dialog === "publish" ? <PublishDialog version={v} year={year} today={today} timeZone={timeZone} incomplete={incomplete} onClose={() => setDialog(null)} /> : null}
    </div>
  );
}
