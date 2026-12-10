"use client";

import { SearchIcon, UsersIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { EmptyNotice } from "@/components/console/states";
import { FormField } from "@/components/console/form-field";
import { PageHeader } from "@/components/school/page-header";
import { ChoiceSelect } from "@/components/tutor-directory/choice-select";
import { Input } from "@/components/ui/input";
import type { GroupClassCardModel } from "@/lib/tutoring/group-classes";
import { DELIVERY_CHOICES } from "@/lib/tutoring/types";
import { ChoiceChips } from "./choice-chips";
import { GroupClassCard } from "./group-class-card";
import { TutoringArea } from "./tutoring-area";

/**
 * "Group classes": the page in its final structure (search, subject chips, filters on the left, a grid of cards on the right)
 * while the group classes themselves arrive with a later milestone. It calls nothing yet: the controls are drawn switched off
 * and the grid says classes are coming. `classes` is where that milestone puts what the API sends.
 */
export function GroupClassesView({ classes = [] }: { classes?: readonly GroupClassCardModel[] }) {
  return <TutoringArea>{() => <GroupClasses classes={classes} />}</TutoringArea>;
}

function GroupClasses({ classes }: { classes: readonly GroupClassCardModel[] }) {
  const t = useTranslations("tutoring.groups");
  const tf = useTranslations("tutorDirectory.filters");
  return (
    <div className="flex flex-col gap-6" data-testid="group-classes">
      <PageHeader icon={UsersIcon} title={t("title")} description={t("subtitle")} />
      <div className="grid items-start gap-6 lg:grid-cols-[18rem_minmax(0,1fr)]">
        <form role="search" aria-label={t("filters")} autoComplete="off" onSubmit={(event) => event.preventDefault()} className="flex flex-col gap-5 rounded-2xl border bg-card p-4">
          <fieldset disabled className="flex flex-col gap-5">
            <legend className="sr-only">{t("filters")}</legend>
            <FormField label={t("search")}>{(props) => <Input {...props} type="search" autoComplete="off" />}</FormField>
            <FormField label={tf("subject")}>{(props) => <ChoiceSelect {...props} value="" noneLabel={tf("any")} options={[]} onChange={() => undefined} />}</FormField>
            <FormField label={tf("level")}>{(props) => <ChoiceSelect {...props} value="" noneLabel={tf("any")} options={[]} onChange={() => undefined} />}</FormField>
            <div className="flex flex-col gap-2">
              <p className="font-semibold">{tf("delivery")}</p>
              <ChoiceChips label={tf("delivery")} value="" options={DELIVERY_CHOICES.map((mode) => ({ value: mode, label: tf(`deliveryOption.${mode}`) }))} onChange={() => undefined} />
            </div>
          </fieldset>
          <p className="text-sm text-muted-foreground">{t("filtersOff")}</p>
        </form>
        <section aria-label={t("results")} className="flex min-w-0 flex-col gap-4">
          <div className="flex flex-wrap gap-2" aria-label={t("subjects")} role="group">
            <span className="inline-flex min-h-11 items-center rounded-full border border-primary bg-accent px-4 text-sm font-semibold text-accent-foreground">{t("all")}</span>
          </div>
          {classes.length === 0 ? (
            <EmptyNotice icon={SearchIcon}>{t("coming")}</EmptyNotice>
          ) : (
            <ul className="grid gap-4 sm:grid-cols-2 xl:grid-cols-3">
              {classes.map((model) => (
                <li key={model.id}>
                  <GroupClassCard model={model} />
                </li>
              ))}
            </ul>
          )}
        </section>
      </div>
    </div>
  );
}
