"use client";

import { ArchiveIcon, ArrowLeftIcon, CopyPlusIcon, PencilIcon, PlayIcon, Trash2Icon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { useFormatDate } from "@/components/calendar-preference";
import { useCan } from "@/components/console/console-context";
import { SECTION_ICONS } from "@/components/console/section-icons";
import { ErrorNotice, LoadingRows } from "@/components/console/states";
import { NothingHere } from "@/components/moderation/nothing-here";
import { ConfirmDialog } from "@/components/school/confirm-dialog";
import { PageHeader, pageContainerClass } from "@/components/school/page-header";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs";
import { Link, useRouter } from "@/i18n/navigation";
import { ApiRequestError } from "@/lib/api-error";
import { errorMessage } from "@/lib/console/errors";
import { P } from "@/lib/console/permissions";
import { activateVersion, ck, deleteVersion } from "@/lib/curriculum/queries";
import { languagesOf } from "@/lib/curriculum/text";
import type { PlatformVersion } from "@/lib/curriculum/types";
import { activationBlock, versionRules } from "@/lib/curriculum/versions";
import { platformSource } from "@/lib/curriculum/source";
import { ContentEditor } from "./content-editor";
import { ImportPanel } from "./import-panel";
import { useCurriculumSubmit } from "./use-submit";
import { useLevels, usePlatformVersion, useSubjects } from "./use-curriculum";
import { CloneVersionDialog, EditVersionDialog, RetireVersionDialog } from "./version-dialogs";
import { Notice } from "@/components/ui/notice";

export function VersionStatusBadge({ status }: { status: string }) {
  const t = useTranslations("console.curriculum.versionStatus");
  const known = status === "DRAFT" || status === "ACTIVE" || status === "RETIRED";
  return <Badge variant={status === "ACTIVE" ? "success" : status === "DRAFT" ? "secondary" : "outline"}>{known ? t(status) : status}</Badge>;
}

type Dialog = "edit" | "clone" | "retire" | "activate" | "delete" | null;

/**
 * One version of an education system: its details and provenance, the actions its status allows (a DRAFT is edited,
 * imported into, activated or deleted; an ACTIVE one only has its name, provenance and end date edited, can be cloned or
 * retired; a RETIRED one can be cloned) and its content. Controls follow the status; the API decides again.
 */
export function VersionView({ versionId }: { versionId: string }) {
  const t = useTranslations("console.curriculum.version");
  const can = useCan(P.curriculumManage);
  const version = usePlatformVersion(versionId);
  const router = useRouter();
  const [dialog, setDialog] = useState<Dialog>(null);
  const close = () => setDialog(null);

  if (!can) return <NothingHere homeHref="/platform" />;
  if (version.isPending) return <LoadingRows rows={4} />;
  if (version.isError) {
    if (version.error instanceof ApiRequestError && version.error.status === 404) return <NothingHere homeHref="/platform/curriculum" />;
    return <ErrorNotice message={errorMessage(version.error, t("failed"))} onRetry={() => void version.refetch()} />;
  }
  const data = version.data;
  const rules = versionRules(data.status);
  const blocked = activationBlock(data);

  return (
    <div className={pageContainerClass("wide")} data-testid="curriculum-version">
      <Link href="/platform/curriculum" className="inline-flex min-h-11 items-center gap-2 self-start text-sm font-semibold text-brand hover:underline">
        <ArrowLeftIcon className="size-4 rtl:rotate-180" aria-hidden />
        {t("back")}
      </Link>
      <PageHeader
        icon={SECTION_ICONS.curriculum}
        title={data.name}
        description={t("subtitle", { system: data.educationSystem.name, label: data.versionLabel })}
        actions={
          <>
            {rules.detailFields.length > 0 ? (
              <Button type="button" variant="outline" onClick={() => setDialog("edit")} data-testid="curriculum-edit-version">
                <PencilIcon aria-hidden />
                {t("edit")}
              </Button>
            ) : null}
            {rules.clone ? (
              <Button type="button" variant="outline" onClick={() => setDialog("clone")} data-testid="curriculum-clone-version">
                <CopyPlusIcon aria-hidden />
                {t("clone")}
              </Button>
            ) : null}
            {rules.activate ? (
              <Button type="button" disabled={blocked !== null} onClick={() => setDialog("activate")} data-testid="curriculum-activate-version">
                <PlayIcon aria-hidden />
                {t("activate")}
              </Button>
            ) : null}
            {rules.retire ? (
              <Button type="button" variant="outline" onClick={() => setDialog("retire")} data-testid="curriculum-retire-version">
                <ArchiveIcon aria-hidden />
                {t("retire")}
              </Button>
            ) : null}
            {rules.remove ? (
              <Button type="button" variant="outline" onClick={() => setDialog("delete")} data-testid="curriculum-delete-version">
                <Trash2Icon aria-hidden />
                {t("delete")}
              </Button>
            ) : null}
          </>
        }
      />

      <Details version={data} />

      {rules.readOnlyReason ? (
        <Notice tone="neutral" role="note" data-testid="curriculum-readonly">
          {t(`readOnly.${rules.readOnlyReason}`)}
        </Notice>
      ) : blocked ? (
        <Notice tone="neutral" role="note" data-testid="curriculum-activation-blocked">
          {t("activationEmpty")}
        </Notice>
      ) : null}

      <Body version={data} />

      {dialog === "edit" ? <EditVersionDialog version={data} fields={rules.detailFields} onClose={close} /> : null}
      {dialog === "clone" ? <CloneVersionDialog version={data} onCreated={(id) => router.push(`/platform/curriculum/versions/${id}`)} onClose={close} /> : null}
      {dialog === "retire" ? <RetireVersionDialog version={data} onClose={close} /> : null}
      {dialog === "activate" ? <ActivateDialog version={data} onClose={close} /> : null}
      {dialog === "delete" ? <DeleteDialog version={data} onDeleted={() => router.push("/platform/curriculum")} onClose={close} /> : null}
    </div>
  );
}

function Body({ version }: { version: PlatformVersion }) {
  const t = useTranslations("console.curriculum.version");
  const levels = useLevels(platformSource, version.id);
  const subjects = useSubjects(platformSource, version.id);
  const rules = versionRules(version.status);
  const languages = languagesOf(...(levels.data ?? []).map((l) => l.name), ...(subjects.data ?? []).map((s) => s.name));
  return (
    <Tabs defaultValue="content" className="gap-0">
      <TabsList variant="line" aria-label={t("tabsLabel")} className="w-full justify-start gap-0 overflow-x-auto rounded-none border-b p-0 group-data-[orientation=horizontal]/tabs:h-12">
        <TabsTrigger value="content" className="h-12 min-h-11 flex-none px-4 font-semibold">
          {t("tabs.content")}
        </TabsTrigger>
        <TabsTrigger value="import" className="h-12 min-h-11 flex-none px-4 font-semibold" data-testid="curriculum-tab-import">
          {t("tabs.import")}
        </TabsTrigger>
      </TabsList>
      <TabsContent value="content" className="pt-4">
        <ContentEditor version={version} rules={rules} />
      </TabsContent>
      <TabsContent value="import" className="pt-4">
        <ImportPanel version={version} rules={rules} languages={languages} />
      </TabsContent>
    </Tabs>
  );
}

function Details({ version }: { version: PlatformVersion }) {
  const t = useTranslations("console.curriculum.version");
  const formatDate = useFormatDate();
  const rows: [string, React.ReactNode][] = [
    [t("fields.status"), <VersionStatusBadge key="status" status={version.status} />],
    [t("fields.from"), formatDate(version.effectiveFrom)],
    [t("fields.to"), version.effectiveTo ? formatDate(version.effectiveTo) : t("openEnded")],
    [t("fields.source"), version.source || t("none")],
    [t("fields.owner"), version.owner || t("none")],
    [t("fields.license"), version.license || t("none")],
    [t("fields.counts"), t("counts", { levels: version.levelCount, subjects: version.subjectCount, topics: version.topicCount, objectives: version.objectiveCount })],
  ];
  return (
    <dl className="grid gap-x-6 gap-y-3 rounded-lg border bg-card p-4 sm:grid-cols-2" data-testid="curriculum-version-details">
      {rows.map(([label, value]) => (
        <div key={label} className="flex flex-col gap-0.5">
          <dt className="text-xs font-bold tracking-wide text-muted-foreground uppercase">{label}</dt>
          <dd className="text-sm font-medium">{value}</dd>
        </div>
      ))}
    </dl>
  );
}

function ActivateDialog({ version, onClose }: { version: PlatformVersion; onClose: () => void }) {
  const t = useTranslations("console.curriculum.activate");
  const save = useCurriculumSubmit({
    mutationFn: async () => activateVersion(version.id),
    invalidate: [ck.version(version.id), ck.versionsAll],
    successMessage: t("done"),
    onSuccess: onClose,
  });
  return (
    <ConfirmDialog
      destructive={false}
      title={t("title", { label: version.versionLabel })}
      description={t("body")}
      confirmLabel={t("confirm")}
      pending={save.isPending}
      error={save.isError ? errorMessage(save.error, t("failed")) : null}
      onConfirm={() => save.mutate()}
      onClose={onClose}
    />
  );
}

function DeleteDialog({ version, onDeleted, onClose }: { version: PlatformVersion; onDeleted: () => void; onClose: () => void }) {
  const t = useTranslations("console.curriculum.deleteVersion");
  const save = useCurriculumSubmit({
    mutationFn: async () => deleteVersion(version.id),
    invalidate: [ck.versionsAll, ck.systems],
    onSuccess: () => {
      onClose();
      onDeleted();
    },
  });
  return (
    <ConfirmDialog
      title={t("title", { label: version.versionLabel })}
      description={t("body")}
      confirmLabel={t("confirm")}
      pending={save.isPending}
      error={save.isError ? errorMessage(save.error, t("failed")) : null}
      onConfirm={() => save.mutate()}
      onClose={onClose}
    />
  );
}
