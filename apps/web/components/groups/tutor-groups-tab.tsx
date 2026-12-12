"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { ArchiveIcon, CalendarPlusIcon, ImageIcon, PencilIcon, PlusIcon, SendIcon, UsersIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { EmptyNotice, ErrorNotice, LoadingRows } from "@/components/console/states";
import { MediaImage } from "@/components/media/media-image";
import { ConfirmDialog } from "@/components/school/confirm-dialog";
import { ToneBadge, useProblemText } from "@/components/tutors/shared";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Link } from "@/i18n/navigation";
import { useAmount } from "@/components/lessons/hooks";
import { GROUPS_GC_MS, archiveClass, fetchMyClasses, gk, submitClass } from "@/lib/groups/queries";
import { classActions, firstInstantOf, tutorSectionHref } from "@/lib/groups/rules";
import type { ClassMine, ClassStatus, SectionSummary } from "@/lib/groups/types";
import { CLASS_REVIEW_REASONS } from "@/lib/tutors/types";
import { knownOr, type Tone } from "@/lib/tutors/view";
import { fetchMyServices, tgk } from "@/lib/tutoring/queries";
import type { TutorProfile } from "@/lib/tutors/types";
import { AreaLine, HomePriceLine } from "./home-parts";
import { useAgesText, SectionChip, useRhythm } from "./parts";
import { ClassFormDialog } from "./class-form-dialog";
import { SectionFormDialog } from "./section-dialogs";

const CLASS_TONES: Record<ClassStatus, Tone> = { DRAFT: "neutral", PENDING_REVIEW: "neutral", PUBLISHED: "good", ARCHIVED: "neutral" };

type Dialog = { kind: "create" } | { kind: "edit"; mine: ClassMine } | { kind: "section"; classId: string } | { kind: "archive"; mine: ClassMine } | null;

/**
 * The tutor's group classes (a tab of the tutor's area): every class with its state, the words and the picture waiting for the
 * review, its weekly times (each opens its own page with the roster and the sessions) and what can be done with it: edit, send to
 * review, add a weekly time, archive. A class is for adults or for children (D64). The API decides every action again and its
 * refusals are shown in its own words; what is typed lives in the dialogs' state only.
 */
export function TutorGroupsTab({ profile, userId }: { profile: TutorProfile; userId: string }) {
  const t = useTranslations("groupClasses.tutor");
  const problemText = useProblemText();
  const [dialog, setDialog] = useState<Dialog>(null);
  const classes = useQuery({ queryKey: gk.mine, queryFn: fetchMyClasses, gcTime: GROUPS_GC_MS, refetchOnWindowFocus: false, retry: false });
  const services = useQuery({ queryKey: tgk.services, queryFn: fetchMyServices, gcTime: GROUPS_GC_MS, retry: false });
  const list = classes.data ?? [];

  return (
    <div className="flex flex-col gap-6" data-testid="tutor-groups">
      <Card>
        <CardHeader>
          <CardTitle>{t("title")}</CardTitle>
          <CardDescription>{t("hint")}</CardDescription>
        </CardHeader>
        <CardContent className="flex flex-col gap-4">
          <div>
            <Button type="button" className="min-h-11" onClick={() => setDialog({ kind: "create" })} data-testid="new-class">
              <PlusIcon aria-hidden />
              {t("newClass")}
            </Button>
          </div>
          {classes.isPending ? <LoadingRows rows={2} /> : null}
          {classes.isError ? <ErrorNotice message={problemText(classes.error, t("loadFailed"))} onRetry={() => void classes.refetch()} /> : null}
          {classes.isSuccess && list.length === 0 ? <EmptyNotice icon={UsersIcon}>{t("empty")}</EmptyNotice> : null}
          <ul className="flex flex-col gap-4" data-testid="tutor-class-list">
            {list.map((mine) => (
              <ClassCard key={mine.id} mine={mine} onEdit={() => setDialog({ kind: "edit", mine })} onSection={() => setDialog({ kind: "section", classId: mine.id ?? "" })} onArchive={() => setDialog({ kind: "archive", mine })} />
            ))}
          </ul>
        </CardContent>
      </Card>
      {dialog?.kind === "create" ? <ClassFormDialog view={services.data} profile={profile} userId={userId} onClose={() => setDialog(null)} /> : null}
      {dialog?.kind === "edit" ? <ClassFormDialog mine={dialog.mine} view={services.data} profile={profile} userId={userId} onClose={() => setDialog(null)} /> : null}
      {dialog?.kind === "section" ? <SectionFormDialog classId={dialog.classId} onClose={() => setDialog(null)} /> : null}
      {dialog?.kind === "archive" ? <ArchiveDialog mine={dialog.mine} onClose={() => setDialog(null)} /> : null}
    </div>
  );
}

/** One class of the tutor: picture, title, state, numbers, who it is for, the review note and the weekly times. */
export function ClassCard({ mine, onEdit, onSection, onArchive }: { mine: ClassMine; onEdit: () => void; onSection: () => void; onArchive: () => void }) {
  const t = useTranslations("groupClasses.tutor");
  const tc = useTranslations("groupClasses.classStatus");
  const amount = useAmount();
  const ages = useAgesText();
  const actions = classActions(mine.status);
  const status = mine.status ?? "DRAFT";
  return (
    <li className="flex flex-col gap-3 rounded-2xl border p-4" data-testid="tutor-class" data-status={status}>
      <div className="flex flex-wrap items-start gap-4">
        <div className="aspect-video w-32 shrink-0 overflow-hidden rounded-xl bg-muted">
          <MediaImage
            mediaId={mine.imageMediaId}
            variant="THUMB"
            alt={t("imageAlt", { title: mine.title ?? "" })}
            width={128}
            height={72}
            className="size-full object-cover"
            fallback={
              <span className="grid size-full place-items-center">
                <ImageIcon className="size-6 text-muted-foreground" aria-hidden />
              </span>
            }
          />
        </div>
        <div className="flex min-w-0 flex-1 flex-col gap-1">
          <div className="flex flex-wrap items-center gap-2">
            <h3 className="text-lg font-bold break-words">{mine.title}</h3>
            <ToneBadge tone={CLASS_TONES[status]} testId="class-status">
              {tc(status)}
            </ToneBadge>
          </div>
          <p className="text-sm text-muted-foreground">
            {[mine.subjectName, ages(mine.ageGroups), t("minutes", { minutes: mine.sessionMinutes ?? 0 }), t("learners", { min: mine.minLearners ?? 0, max: mine.maxLearners ?? 0 })].filter(Boolean).join(" · ")}
          </p>
          {mine.deliveryMode === "HOME" ? (
            <>
              <AreaLine area={mine.area} />
              <HomePriceLine pricePerSessionMinor={mine.pricePerSessionMinor} currencyCode={mine.currencyCode} />
            </>
          ) : (
            <p className="text-sm font-semibold">{t("perSession", { amount: amount(mine.pricePerSessionMinor, mine.currencyCode) })}</p>
          )}
          {status === "PENDING_REVIEW" ? (
            <p role="status" className="text-sm text-muted-foreground" data-testid="class-in-review">
              {t("inReview")}
              {mine.everApproved ? ` ${t("inReviewRunning")}` : ""}
            </p>
          ) : null}
          {status === "DRAFT" && mine.reasonCode ? (
            <p role="status" className="text-sm font-medium" data-testid="class-returned">
              {t("returned", { reason: t(`reason.${knownOr(mine.reasonCode, CLASS_REVIEW_REASONS, "OTHER")}`) })}
            </p>
          ) : null}
        </div>
      </div>
      <Sections mine={mine} />
      <div className="flex flex-wrap gap-2">
        {actions.edit ? (
          <Button type="button" variant="outline" className="min-h-11" onClick={onEdit} data-testid="edit-class">
            <PencilIcon aria-hidden />
            {t("edit")}
          </Button>
        ) : null}
        {actions.submit ? <SubmitButton classId={mine.id ?? ""} /> : null}
        {actions.addSection ? (
          <Button type="button" variant="outline" className="min-h-11" onClick={onSection} data-testid="add-section">
            <CalendarPlusIcon aria-hidden />
            {t("addTime")}
          </Button>
        ) : null}
        {actions.archive ? (
          <Button type="button" variant="ghost" className="min-h-11" onClick={onArchive} data-testid="archive-class">
            <ArchiveIcon aria-hidden />
            {t("archive")}
          </Button>
        ) : null}
      </div>
    </li>
  );
}

function Sections({ mine }: { mine: ClassMine }) {
  const t = useTranslations("groupClasses.tutor");
  const sections = mine.sections ?? [];
  if (sections.length === 0) return <p className="text-sm text-muted-foreground">{t("noTimes")}</p>;
  return (
    <ul className="flex flex-col gap-2" aria-label={t("times")} data-testid="tutor-class-times">
      {sections.map((section) => (
        <SectionLine key={section.id} section={section} minutes={mine.sessionMinutes} maxLearners={mine.maxLearners} home={mine.deliveryMode === "HOME"} />
      ))}
    </ul>
  );
}

function SectionLine({ section, minutes, maxLearners, home }: { section: SectionSummary; minutes: number | undefined; maxLearners: number | undefined; home: boolean }) {
  const t = useTranslations("groupClasses.tutor");
  const rhythm = useRhythm();
  return (
    <li>
      <Link href={tutorSectionHref(section.id ?? "")} className="flex flex-wrap items-center gap-3 rounded-xl border bg-card p-3 hover:bg-accent/40" data-testid="tutor-section-line">
        <div className="min-w-0 flex-1">
          <p className="font-semibold">{rhythm.line({ firstSessionAt: firstInstantOf(section) }, minutes)}</p>
          <p className="text-sm text-muted-foreground">
            {home ? t("sessionsAndPlacesHome", { sessions: section.sessionCount ?? 0, accepted: section.confirmed ?? 0, max: maxLearners ?? 0 }) : t("sessionsAndPlaces", { sessions: section.sessionCount ?? 0, taken: section.seatsTaken ?? 0, max: maxLearners ?? 0, paid: section.confirmed ?? 0 })}
          </p>
        </div>
        <SectionChip status={section.status} />
      </Link>
    </li>
  );
}

function SubmitButton({ classId }: { classId: string }) {
  const t = useTranslations("groupClasses.tutor");
  const problemText = useProblemText();
  const client = useQueryClient();
  const submit = useMutation({
    gcTime: 0,
    mutationFn: () => submitClass(classId),
    onSuccess: () => client.invalidateQueries({ queryKey: gk.mine }),
  });
  return (
    <div className="flex flex-col gap-1">
      <Button type="button" className="min-h-11" disabled={submit.isPending} onClick={() => submit.mutate()} data-testid="submit-class">
        <SendIcon aria-hidden />
        {t("submit")}
      </Button>
      {submit.isError ? (
        <p role="alert" className="text-sm font-medium text-destructive">
          {problemText(submit.error, t("submitFailed"))}
        </p>
      ) : null}
    </div>
  );
}

function ArchiveDialog({ mine, onClose }: { mine: ClassMine; onClose: () => void }) {
  const t = useTranslations("groupClasses.tutor.archiveDialog");
  const problemText = useProblemText();
  const client = useQueryClient();
  const archive = useMutation({
    gcTime: 0,
    mutationFn: () => archiveClass(mine.id ?? ""),
    onSuccess: async () => {
      await client.invalidateQueries({ queryKey: gk.mine });
      onClose();
    },
  });
  return (
    <ConfirmDialog
      title={t("title")}
      description={t("body")}
      confirmLabel={t("confirm")}
      pending={archive.isPending}
      error={archive.isError ? problemText(archive.error, t("failed")) : null}
      onConfirm={() => archive.mutate()}
      onClose={onClose}
    />
  );
}
