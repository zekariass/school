"use client";

import { useQueryClient } from "@tanstack/react-query";
import { ImageIcon, UsersIcon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useState } from "react";
import { FormField } from "@/components/console/form-field";
import { ImageUploader } from "@/components/media/image-uploader";
import { MediaImage } from "@/components/media/media-image";
import { FormDialog } from "@/components/school/form-dialog";
import { useProblemText, useTutorMutation } from "@/components/tutors/shared";
import { Input } from "@/components/ui/input";
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select";
import { Textarea } from "@/components/ui/textarea";
import { formatMoney, minorToInput } from "@/lib/fees/money";
import { homeAreaOptions } from "@/lib/groups/places";
import { createClass, gk, updateClass } from "@/lib/groups/queries";
import { CLASS_LIMITS, EMPTY_CLASS, classProblems, draftOfClass, returnsToReview, toClassCreate, toClassUpdate, type Audience, type ClassDraft, type ClassProblem } from "@/lib/groups/rules";
import { CHILD_AGE_GROUPS, type AgeGroup, type ClassCreate, type ClassMine, type ClassUpdate, type MediaFormat } from "@/lib/groups/types";
import { localName } from "@/lib/tutor-directory/view";
import { priceProblemOf } from "@/lib/tutoring/service-form";
import type { ServicesView } from "@/lib/tutoring/types";
import type { TutorProfile } from "@/lib/tutors/types";
import { Notice } from "@/components/ui/notice";

type Vars = { create: ClassCreate } | { update: ClassUpdate };

/**
 * Create or change a group class: title, description, subject (one of the tutor's own), classroom (video or audio), **who it is for
 * (D64: adults, or children's age groups; never both)**, the price of one session per learner (the platform's price floor is
 * announced by the API when the price is too low and shown beside the field), the length of a session (one of the platform's
 * lengths), the fewest and most learners, and a picture. The picture is an upload of purpose GROUP_CLASS and is **reviewed
 * with the listing**: it must show nobody but the tutor, never a child. What is typed lives in this dialog's state only. A new
 * class keeps its `Idempotency-Key` only while the same form is retried after a lost answer.
 */
export function ClassFormDialog({ mine, view, profile, userId, onClose }: { mine?: ClassMine; view: ServicesView | undefined; profile: TutorProfile; userId: string; onClose: () => void }) {
  const t = useTranslations("groupClasses.tutor.form");
  const td = useTranslations("tutorDirectory");
  const locale = useLocale();
  const problemText = useProblemText();
  const queryClient = useQueryClient();
  const currency = view?.currencyCode;
  const [draft, setDraft] = useState<ClassDraft>(() => (mine ? draftOfClass(mine, (minor) => (currency ? minorToInput(minor, currency) : String(minor))) : EMPTY_CLASS));
  const [submitted, setSubmitted] = useState(false);
  const problems = classProblems(draft, currency, view?.durations);
  const set = (patch: Partial<ClassDraft>) => setDraft((current) => ({ ...current, ...patch }));
  const has = (problem: ClassProblem) => submitted && problems.includes(problem);

  const save = useTutorMutation(
    async (vars: Vars, key) => ("create" in vars ? createClass(vars.create, key) : updateClass(mine?.id ?? "", vars.update)),
    async () => {
      await queryClient.invalidateQueries({ queryKey: gk.mine });
      onClose();
    },
  );
  const refusal = priceProblemOf(save.error);
  const refusedFloor = refusal?.code === "tutoring.price_below_floor" ? refusal.floorMinor : undefined;
  const update = mine && currency ? toClassUpdate(draft, mine, currency) : null;

  const toggleGroup = (group: AgeGroup, on: boolean) => set({ childGroups: on ? [...draft.childGroups, group] : draft.childGroups.filter((g) => g !== group) });
  const durations = view?.durations ?? [];
  // M47d: a class at a place (no money through the platform) is offered only where home tutorials are on; its delivery is fixed once it exists
  const home = draft.delivery === "HOME";
  const areas = homeAreaOptions(view?.services, (names) => localName(names, locale));
  const canChooseDelivery = !mine && view?.homeEnabled === true;

  return (
    <FormDialog
      title={mine ? t("editTitle") : t("addTitle")}
      description={t("hint")}
      icon={UsersIcon}
      submitLabel={mine ? t("saveChanges") : t("add")}
      pending={save.isPending}
      error={save.isError && !refusal ? problemText(save.error, t("saveFailed")) : refusal?.code === "tutoring.fx_rate_missing" ? problemText(save.error, t("saveFailed")) : null}
      onClose={onClose}
      onSubmit={() => {
        setSubmitted(true);
        if (problems.length > 0 || !currency) return;
        if (mine) {
          if (update) save.mutate({ update });
          else onClose();
        } else save.mutate({ create: toClassCreate(draft, currency) });
      }}
      className="sm:max-w-2xl"
    >
      {canChooseDelivery ? (
        <fieldset className="flex flex-col gap-2" data-testid="class-delivery">
          <legend className="text-sm font-medium">{t("delivery")}</legend>
          <div className="flex flex-wrap gap-x-6">
            {(["ONLINE", "HOME"] as const).map((delivery) => (
              <label key={delivery} className="flex min-h-11 items-center gap-3 text-sm">
                <input type="radio" name="class-delivery" className="size-5 accent-primary" checked={draft.delivery === delivery} onChange={() => set({ delivery })} />
                {t(`deliveryOption.${delivery}`)}
              </label>
            ))}
          </div>
          <p className="text-sm text-muted-foreground">{home ? t("deliveryHomeHint") : t("deliveryOnlineHint")}</p>
        </fieldset>
      ) : null}
      <FormField label={t("title")} hint={t("titleHint", { min: CLASS_LIMITS.titleMin, max: CLASS_LIMITS.titleMax })} error={has("titleShort") ? t("problem.titleShort", { min: CLASS_LIMITS.titleMin }) : has("titleLong") ? t("problem.titleLong", { max: CLASS_LIMITS.titleMax }) : null}>
        {(props) => <Input {...props} autoComplete="off" value={draft.title} onChange={(e) => set({ title: e.target.value })} />}
      </FormField>
      <FormField
        label={t("description")}
        hint={t("descriptionHint", { max: CLASS_LIMITS.descriptionMax })}
        error={has("descriptionRequired") ? t("problem.descriptionRequired") : has("descriptionLong") ? t("problem.descriptionLong", { max: CLASS_LIMITS.descriptionMax }) : null}
      >
        {(props) => <Textarea {...props} value={draft.description} onChange={(e) => set({ description: e.target.value })} />}
      </FormField>

      <div className="grid gap-3 sm:grid-cols-2">
        <FormField label={t("subject")} error={has("subjectRequired") ? t("problem.subjectRequired") : null}>
          {(props) => (
            <Select value={draft.subjectId} onValueChange={(subjectId) => set({ subjectId })}>
              <SelectTrigger {...props} className="w-full">
                <SelectValue placeholder={t("chooseSubject")} />
              </SelectTrigger>
              <SelectContent>
                {(profile.subjects ?? []).flatMap((subject) => (subject.id ? [<SelectItem key={subject.id} value={subject.id}>{subject.subjectName}</SelectItem>] : []))}
              </SelectContent>
            </Select>
          )}
        </FormField>
        {home ? (
          <FormField label={t("area")} hint={t("areaHint")} error={has("areaRequired") ? t("problem.areaRequired") : null}>
            {(props) => (
              <Select value={draft.areaId} onValueChange={(areaId) => set({ areaId })}>
                <SelectTrigger {...props} className="w-full" data-testid="class-area">
                  <SelectValue placeholder={t("chooseArea")} />
                </SelectTrigger>
                <SelectContent>
                  {areas.map((area) => (
                    <SelectItem key={area.value} value={area.value}>
                      {area.label}
                    </SelectItem>
                  ))}
                </SelectContent>
              </Select>
            )}
          </FormField>
        ) : (
          <FormField label={t("media")} hint={t("mediaHint")}>
            {(props) => (
              <Select value={draft.mediaFormat} onValueChange={(value) => set({ mediaFormat: value as MediaFormat })}>
                <SelectTrigger {...props} className="w-full">
                  <SelectValue />
                </SelectTrigger>
                <SelectContent>
                  <SelectItem value="VIDEO">{t("mediaOption.VIDEO")}</SelectItem>
                  <SelectItem value="AUDIO">{t("mediaOption.AUDIO")}</SelectItem>
                </SelectContent>
              </Select>
            )}
          </FormField>
        )}
      </div>

      <fieldset className="flex flex-col gap-2" data-testid="class-audience">
        <legend className="text-sm font-medium">{t("audience")}</legend>
        <div className="flex flex-wrap gap-x-6">
          {(["CHILDREN", "ADULTS"] as const satisfies readonly Audience[]).map((audience) => (
            <label key={audience} className="flex min-h-11 items-center gap-3 text-sm">
              <input type="radio" name="class-audience" className="size-5 accent-primary" checked={draft.audience === audience} onChange={() => set({ audience })} />
              {t(`audienceOption.${audience}`)}
            </label>
          ))}
        </div>
        {draft.audience === "CHILDREN" ? (
          <div className="flex flex-wrap gap-x-6" role="group" aria-label={t("childGroups")}>
            {CHILD_AGE_GROUPS.map((group) => (
              <label key={group} className="flex min-h-11 items-center gap-3 text-sm">
                <input type="checkbox" className="size-5 accent-primary" checked={draft.childGroups.includes(group)} onChange={(e) => toggleGroup(group, e.target.checked)} />
                {td(`age.${group}`)}
              </label>
            ))}
          </div>
        ) : null}
        <p className="text-sm text-muted-foreground">{t("audienceHint")}</p>
        {has("ageGroupsRequired") ? (
          <p role="alert" className="text-sm font-medium text-destructive">
            {t("problem.ageGroupsRequired")}
          </p>
        ) : null}
      </fieldset>

      <div className="grid gap-3 sm:grid-cols-2">
        <FormField
          label={currency ? t(home ? "homePrice" : "price", { currency }) : t("priceNoCurrency")}
          hint={home ? t("homePriceHint") : refusedFloor !== undefined && currency ? t("floor", { amount: formatMoney(refusedFloor, currency, locale) }) : t("priceHint")}
          error={has("priceInvalid") ? t("problem.priceInvalid") : refusedFloor !== undefined && currency ? t("problem.belowFloor", { amount: formatMoney(refusedFloor, currency, locale) }) : null}
        >
          {(props) => <Input {...props} inputMode="decimal" autoComplete="off" value={draft.price} onChange={(e) => set({ price: e.target.value })} />}
        </FormField>
        <FormField label={t("minutes")} error={has("minutesRequired") ? t("problem.minutesRequired") : null}>
          {(props) => (
            <Select value={draft.minutes} onValueChange={(minutes) => set({ minutes })}>
              <SelectTrigger {...props} className="w-full">
                <SelectValue placeholder={t("chooseMinutes")} />
              </SelectTrigger>
              <SelectContent>
                {durations.map((minutes) => (
                  <SelectItem key={minutes} value={String(minutes)}>
                    {t("minutesOption", { minutes })}
                  </SelectItem>
                ))}
              </SelectContent>
            </Select>
          )}
        </FormField>
        <FormField label={t("minLearners")} hint={t("minLearnersHint")} error={has("learnersInvalid") ? t("problem.learnersInvalid", { max: CLASS_LIMITS.learnersMax }) : has("learnersOrder") ? t("problem.learnersOrder") : null}>
          {(props) => <Input {...props} inputMode="numeric" value={draft.minLearners} onChange={(e) => set({ minLearners: e.target.value })} />}
        </FormField>
        <FormField label={t("maxLearners")}>{(props) => <Input {...props} inputMode="numeric" value={draft.maxLearners} onChange={(e) => set({ maxLearners: e.target.value })} />}</FormField>
      </div>

      <fieldset className="flex flex-col gap-2" data-testid="class-image">
        <legend className="text-sm font-medium">{t("image")}</legend>
        <Notice tone="warning" role="note" data-testid="class-image-note">
          {t("imageNote")}
        </Notice>
        <div className="aspect-video w-48 overflow-hidden rounded-lg bg-muted">
          <MediaImage
            mediaId={draft.imageMediaId || undefined}
            variant="THUMB"
            alt={t("imageAlt")}
            width={192}
            height={108}
            className="size-full object-cover"
            fallback={
              <span className="grid size-full place-items-center">
                <ImageIcon className="size-8 text-muted-foreground" aria-hidden />
              </span>
            }
          />
        </div>
        <ImageUploader
          purpose="GROUP_CLASS"
          // the picture belongs to the tutor's own account: the API fills a missing context only for an avatar
          context={{ type: "USER", id: userId }}
          hasImage={!!draft.imageMediaId}
          labels={{ choose: t("imageChoose"), change: t("imageChange"), remove: t("imageRemove") }}
          onUploaded={async (mediaId) => set({ imageMediaId: mediaId })}
          onRemove={async () => set({ imageMediaId: "" })}
        />
        {mine && returnsToReview(update) ? (
          <p role="status" className="text-sm text-muted-foreground" data-testid="class-review-warning">
            {t("reviewWarning")}
          </p>
        ) : null}
      </fieldset>
    </FormDialog>
  );
}
