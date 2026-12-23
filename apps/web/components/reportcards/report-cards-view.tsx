"use client";

import { FileBadgeIcon, PlusIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { lazy, Suspense, useState } from "react";
import { EmptyNotice, ErrorNotice, LoadingRows } from "@/components/console/states";
import { PageHeader, pageContainerClass } from "@/components/school/page-header";
import { RequirePermission } from "@/components/school/require-permission";
import { useSchool } from "@/components/school/school-context";
import { Button } from "@/components/ui/button";
import { errorMessage } from "@/lib/console/errors";
import { SP } from "@/lib/school/access";
import { staffViews, type StaffView } from "@/lib/reportcards/view";
import { cn } from "@/lib/utils";
import { RegistryView } from "./registry-view";
import { useDocumentCapabilities } from "./use-reportcards";
import { ChipCheck } from "@/components/ui/chip";
import { Notice } from "@/components/ui/notice";

// The forms and the request queue are loaded when they are opened.
const IssueView = lazy(() => import("./issue-view").then((m) => ({ default: m.IssueView })));
const RequestsView = lazy(() => import("./requests-view").then((m) => ({ default: m.RequestsView })));
const TranscriptDialog = lazy(() => import("./transcript-dialog").then((m) => ({ default: m.TranscriptDialog })));

/**
 * Report cards and transcripts of a school: the registry, issuing a class's cards, preparing a transcript and the families'
 * requests. Everything follows `GET .../documents/capabilities`; no mark, average or rank is shown here (they exist only inside
 * the PDF).
 */
export function ReportCardsView() {
  return (
    <RequirePermission anyOf={[SP.reportCardsIssue, SP.reportCardsSign, SP.gradingRead, SP.gradingManage]}>
      <Content />
    </RequirePermission>
  );
}

function Content() {
  const t = useTranslations("school.reportcards");
  const { school } = useSchool();
  const capabilities = useDocumentCapabilities(school.id);
  const [view, setView] = useState<StaffView>("registry");
  const [preparing, setPreparing] = useState(false);
  const caps = capabilities.data;
  const canPrepare = caps?.enabled === true && caps.canIssue === true && caps.readyToIssue === true;

  return (
    <div className={pageContainerClass("wide")} data-testid="report-cards">
      <PageHeader
        icon={FileBadgeIcon}
        title={t("title")}
        description={t("subtitle")}
        actions={
          canPrepare ? (
            <Button type="button" onClick={() => setPreparing(true)} data-testid="transcript-new">
              <PlusIcon aria-hidden />
              {t("transcript.new")}
            </Button>
          ) : null
        }
      />
      {capabilities.isPending ? (
        <LoadingRows rows={3} />
      ) : capabilities.isError ? (
        <ErrorNotice message={errorMessage(capabilities.error, t("loadFailed"))} onRetry={() => void capabilities.refetch()} />
      ) : !capabilities.data.enabled ? (
        <EmptyNotice icon={FileBadgeIcon}>{t("notEnabled")}</EmptyNotice>
      ) : (
        <>
          {capabilities.data.canIssue && !capabilities.data.readyToIssue ? (
            <Notice tone="neutral" role="status">
              {t("notReady")}
            </Notice>
          ) : null}
          {staffViews(capabilities.data).length > 1 ? (
            <div role="group" aria-label={t("views.label")} className="flex flex-wrap gap-2">
              {staffViews(capabilities.data).map((value) => (
                <button
                  key={value}
                  type="button"
                  aria-pressed={view === value}
                  onClick={() => setView(value)}
                  data-testid={`documents-view-${value}`}
                  className={cn("inline-flex min-h-11 items-center justify-center gap-2 rounded-md border-[1.5px] px-4 text-sm font-medium", view === value ? "border-2 border-primary bg-primary-soft text-brand" : "border-input bg-raised hover:bg-pressed")}
                >
                  <ChipCheck selected={view === value} />
                  {t(`views.${value}`)}
                </button>
              ))}
            </div>
          ) : null}
          <Suspense fallback={<LoadingRows rows={3} />}>
            {view === "issue" && capabilities.data.canIssue ? (
              <IssueView caps={capabilities.data} />
            ) : view === "requests" && capabilities.data.canIssue ? (
              <RequestsView caps={capabilities.data} />
            ) : (
              <RegistryView caps={capabilities.data} />
            )}
            {preparing ? <TranscriptDialog caps={capabilities.data} onClose={() => setPreparing(false)} /> : null}
          </Suspense>
        </>
      )}
    </div>
  );
}
