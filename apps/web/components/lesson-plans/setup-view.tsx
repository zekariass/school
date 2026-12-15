"use client";

import { useMutation, useQueryClient } from "@tanstack/react-query";
import { ArrowLeftIcon, CopyIcon, LayoutListIcon, LockKeyholeIcon, NotebookPenIcon, PlusIcon, SettingsIcon, UserMinusIcon, UserPlusIcon, UsersIcon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useState } from "react";
import { toast } from "sonner";
import { EmptyNotice, ErrorNotice, LoadingRows } from "@/components/console/states";
import { ConfirmDialog } from "@/components/school/confirm-dialog";
import { pageContainerClass, PageHeader } from "@/components/school/page-header";
import { useSchool } from "@/components/school/school-context";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs";
import { Link } from "@/i18n/navigation";
import { errorMessage } from "@/lib/console/errors";
import { pickText } from "@/lib/curriculum/text";
import { lessonPlansPath } from "@/lib/lesson-plans/paths";
import { lpk, removeReviewer, setTemplateActive } from "@/lib/lesson-plans/queries";
import { groupReviewers, ownTemplates, sharedTemplates } from "@/lib/lesson-plans/setup";
import type { LessonPlanReviewer, Template } from "@/lib/lesson-plans/types";
import { SampleNotice } from "./badges";
import { LessonPlansGate } from "./gate";
import { ReviewerDialog } from "./reviewer-dialog";
import { TemplateDialog, type TemplateDialogMode } from "./template-dialog";
import { useAllTemplates, useReviewers } from "./use-lesson-plans";

/**
 * The school's own lesson-plan formats and the appointed reviewers (heads of department), for people the API says may manage
 * them (`capabilities.canManage`). Formats are data: a format never changes, so changing one makes its next version; the
 * platform's formats are shown to be copied from, never changed here. Samples are labelled as not official.
 */
export function LessonPlanSetupView() {
  const t = useTranslations("school.lessonPlans.setup");
  return (
    <div className={pageContainerClass("wide")}>
      <PageHeader icon={SettingsIcon} title={t("title")} description={t("subtitle")} actions={<BackLink />} />
      <LessonPlansGate>
        {(caps) =>
          caps.canManage ? (
            <Tabs defaultValue="formats">
              <TabsList aria-label={t("tabsLabel")} className="w-full justify-start overflow-x-auto group-data-[orientation=horizontal]/tabs:h-11">
                <TabsTrigger value="formats" className="min-h-10 flex-none px-4" data-testid="lesson-plans-setup-tab-formats">
                  {t("tabs.formats")}
                </TabsTrigger>
                <TabsTrigger value="reviewers" className="min-h-10 flex-none px-4" data-testid="lesson-plans-setup-tab-reviewers">
                  {t("tabs.reviewers")}
                </TabsTrigger>
              </TabsList>
              <TabsContent value="formats" className="flex flex-col gap-4 pt-4">
                <FormatsPanel />
              </TabsContent>
              <TabsContent value="reviewers" className="flex flex-col gap-4 pt-4">
                <ReviewersPanel />
              </TabsContent>
            </Tabs>
          ) : (
            <EmptyNotice icon={LockKeyholeIcon}>{t("notAvailable")}</EmptyNotice>
          )
        }
      </LessonPlansGate>
    </div>
  );
}

function BackLink() {
  const t = useTranslations("school.lessonPlans.setup");
  const { school } = useSchool();
  return (
    <Button asChild variant="outline" className="min-h-11">
      <Link href={lessonPlansPath(school.slug)}>
        <ArrowLeftIcon aria-hidden />
        {t("back")}
      </Link>
    </Button>
  );
}

// --- formats -------------------------------------------------------------------------------------------------

export function FormatsPanel() {
  const t = useTranslations("school.lessonPlans.setup.formats");
  const templates = useAllTemplates();
  const [dialog, setDialog] = useState<TemplateDialogMode | null>(null);
  const own = ownTemplates(templates.data);
  const shared = sharedTemplates(templates.data);

  return (
    <>
      <p className="text-sm text-muted-foreground">{t("help")}</p>
      <div>
        <Button type="button" className="min-h-11" onClick={() => setDialog({ kind: "new" })} data-testid="lesson-plan-template-new">
          <PlusIcon aria-hidden />
          {t("new")}
        </Button>
      </div>
      {templates.isPending ? (
        <LoadingRows rows={3} />
      ) : templates.isError ? (
        <ErrorNotice message={errorMessage(templates.error, t("loadFailed"))} onRetry={() => void templates.refetch()} />
      ) : (
        <>
          <section aria-labelledby="own-formats" className="flex flex-col gap-2">
            <h2 id="own-formats" className="text-lg font-semibold">
              {t("ownTitle")}
            </h2>
            {own.length === 0 ? (
              <EmptyNotice icon={LayoutListIcon}>{t("ownEmpty")}</EmptyNotice>
            ) : (
              <ul className="flex flex-col gap-2">
                {own.map((template) => (
                  <TemplateRow key={template.id} template={template} onDialog={setDialog} own />
                ))}
              </ul>
            )}
          </section>
          <section aria-labelledby="shared-formats" className="flex flex-col gap-2">
            <h2 id="shared-formats" className="text-lg font-semibold">
              {t("sharedTitle")}
            </h2>
            <p className="text-sm text-muted-foreground">{t("sharedHelp")}</p>
            {shared.length === 0 ? (
              <p role="status" className="text-sm text-muted-foreground">
                {t("sharedEmpty")}
              </p>
            ) : (
              <ul className="flex flex-col gap-2">
                {shared.map((template) => (
                  <TemplateRow key={template.id} template={template} onDialog={setDialog} own={false} />
                ))}
              </ul>
            )}
            {shared.some((template) => template.sample) ? <SampleNotice /> : null}
          </section>
        </>
      )}
      {dialog ? <TemplateDialog mode={dialog} onClose={() => setDialog(null)} /> : null}
    </>
  );
}

function TemplateRow({ template, own, onDialog }: { template: Template; own: boolean; onDialog: (mode: TemplateDialogMode) => void }) {
  const t = useTranslations("school.lessonPlans.setup.formats");
  const tl = useTranslations("school.lessonPlans.levels");
  const locale = useLocale();
  const { school } = useSchool();
  const queryClient = useQueryClient();
  const [retiring, setRetiring] = useState(false);
  const name = pickText(template.name, locale);

  const retire = useMutation({
    gcTime: 0,
    mutationFn: () => setTemplateActive(school.id, template.id, false),
    onSuccess: async () => {
      await queryClient.invalidateQueries({ queryKey: lpk.templatesRoot(school.id) });
      toast.success(t("retired"));
      setRetiring(false);
    },
  });

  return (
    <li className="flex flex-col gap-3 rounded-2xl border bg-card p-4" data-testid="lesson-plan-template-row">
      <div className="flex flex-wrap items-center gap-2">
        <span className="min-w-0 flex-1 font-semibold break-words">{name}</span>
        <Badge variant="secondary">{tl(template.planLevel)}</Badge>
        {template.isDefault ? <Badge>{t("default")}</Badge> : null}
        {template.sample ? <Badge variant="outline">{t("sample")}</Badge> : null}
      </div>
      <p className="text-sm text-muted-foreground">
        {[t(`source.${template.source}`), t("version", { number: template.templateVersion }), t("sections", { count: template.fields.length })].join(" · ")}
      </p>
      <ol className="flex flex-wrap gap-1.5" aria-label={t("sectionsLabel")}>
        {template.fields.map((field) => (
          <li key={field.key} className="rounded-full bg-muted px-2.5 py-1 text-xs">
            {pickText(field.label, locale)}
            {field.required ? <span aria-hidden> *</span> : null}
          </li>
        ))}
      </ol>
      <div className="flex flex-wrap gap-2">
        {own ? (
          <>
            <Button type="button" variant="outline" className="min-h-11" onClick={() => onDialog({ kind: "version", from: template })} data-testid="lesson-plan-template-version">
              <PlusIcon aria-hidden />
              {t("newVersion")}
            </Button>
            <Button type="button" variant="outline" className="min-h-11" onClick={() => onDialog({ kind: "copy", from: template })}>
              <CopyIcon aria-hidden />
              {t("copy")}
            </Button>
            <Button type="button" variant="ghost" className="min-h-11" onClick={() => { retire.reset(); setRetiring(true); }}>
              {t("retire")}
            </Button>
          </>
        ) : (
          <Button type="button" variant="outline" className="min-h-11" onClick={() => onDialog({ kind: "copy", from: template })} data-testid="lesson-plan-template-copy">
            <CopyIcon aria-hidden />
            {t("copy")}
          </Button>
        )}
      </div>
      {retiring ? (
        <ConfirmDialog
          title={t("retireTitle", { name })}
          description={t("retireBody")}
          confirmLabel={t("retireConfirm")}
          pending={retire.isPending}
          error={retire.isError ? errorMessage(retire.error, t("retireFailed")) : null}
          onConfirm={() => retire.mutate()}
          onClose={() => setRetiring(false)}
        />
      ) : null}
    </li>
  );
}

// --- reviewers -----------------------------------------------------------------------------------------------

export function ReviewersPanel() {
  const t = useTranslations("school.lessonPlans.setup.reviewers");
  const reviewers = useReviewers();
  const [adding, setAdding] = useState(false);
  const [removing, setRemoving] = useState<LessonPlanReviewer | null>(null);
  const groups = groupReviewers(reviewers.data);

  return (
    <>
      <p className="text-sm text-muted-foreground">{t("help")}</p>
      <div>
        <Button type="button" className="min-h-11" onClick={() => setAdding(true)} data-testid="lesson-plan-reviewer-add">
          <UserPlusIcon aria-hidden />
          {t("add")}
        </Button>
      </div>
      {reviewers.isPending ? (
        <LoadingRows rows={3} />
      ) : reviewers.isError ? (
        <ErrorNotice message={errorMessage(reviewers.error, t("loadFailed"))} onRetry={() => void reviewers.refetch()} />
      ) : groups.length === 0 ? (
        <EmptyNotice icon={UsersIcon}>{t("empty")}</EmptyNotice>
      ) : (
        groups.map((group) => (
          <section key={group.subjectId ?? "all"} className="flex flex-col gap-2" aria-label={group.subjectName ?? t("allSubjects")}>
            <h2 className="flex items-center gap-2 text-lg font-semibold">
              <NotebookPenIcon aria-hidden className="size-5 text-primary" />
              {group.subjectName ?? t("allSubjects")}
            </h2>
            <ul className="flex flex-col gap-2">
              {group.reviewers.map((reviewer) => (
                <li key={reviewer.id} className="flex flex-wrap items-center gap-3 rounded-2xl border bg-card p-3" data-testid="lesson-plan-reviewer-row">
                  <span className="min-w-0 flex-1 font-semibold break-words">{reviewer.displayName ?? ""}</span>
                  <Button type="button" variant="outline" className="min-h-11" onClick={() => setRemoving(reviewer)}>
                    <UserMinusIcon aria-hidden />
                    {t("remove")}
                    <span className="sr-only"> {reviewer.displayName ?? ""}</span>
                  </Button>
                </li>
              ))}
            </ul>
          </section>
        ))
      )}
      {adding ? <ReviewerDialog current={reviewers.data ?? []} onClose={() => setAdding(false)} /> : null}
      {removing ? <RemoveReviewer reviewer={removing} onClose={() => setRemoving(null)} /> : null}
    </>
  );
}

function RemoveReviewer({ reviewer, onClose }: { reviewer: LessonPlanReviewer; onClose: () => void }) {
  const t = useTranslations("school.lessonPlans.setup.reviewers");
  const { school } = useSchool();
  const queryClient = useQueryClient();
  const remove = useMutation({
    gcTime: 0,
    mutationFn: () => removeReviewer(school.id, reviewer.id),
    onSuccess: async () => {
      await queryClient.invalidateQueries({ queryKey: lpk.reviewers(school.id) });
      toast.success(t("removed"));
      onClose();
    },
  });
  return (
    <ConfirmDialog
      title={t("removeTitle", { name: reviewer.displayName ?? "" })}
      description={t("removeBody")}
      confirmLabel={t("removeConfirm")}
      pending={remove.isPending}
      error={remove.isError ? errorMessage(remove.error, t("removeFailed")) : null}
      onConfirm={() => remove.mutate()}
      onClose={onClose}
    />
  );
}
