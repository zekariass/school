"use client";

import { useQueryClient } from "@tanstack/react-query";
import { GraduationCapIcon, Loader2Icon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useId, useState } from "react";
import { FormField } from "@/components/console/form-field";
import { PageHeader } from "@/components/school/page-header";
import { Button } from "@/components/ui/button";
import { Card, CardContent } from "@/components/ui/card";
import { Input } from "@/components/ui/input";
import { Textarea } from "@/components/ui/textarea";
import { fieldErrors } from "@/lib/console/errors";
import { LIMITS } from "@/lib/tutors/types";
import { createProfile, tk } from "@/lib/tutors/queries";
import { draftOf, profileProblems, yearsOf, type ProfileDraft } from "@/lib/tutors/view";
import { InlineProblem, useTutorMutation } from "./shared";

/** The name of a region in the page's language; the code itself when the browser cannot name it. */
function regionName(code: string, locale: string): string {
  try {
    return new Intl.DisplayNames([locale], { type: "region" }).of(code) ?? code;
  } catch {
    return code;
  }
}

/**
 * The one form that creates a tutor profile. The country is the one the API's capabilities named (never typed and
 * never a constant); the adult declaration is required (a reviewer checks it against the identity document).
 */
export function CreateProfile({ countryCode }: { countryCode: string }) {
  const t = useTranslations("tutors");
  const locale = useLocale();
  const queryClient = useQueryClient();
  const adultId = useId();
  const [draft, setDraft] = useState<ProfileDraft>(draftOf(undefined));
  const [adult, setAdult] = useState(false);
  const [showErrors, setShowErrors] = useState(false);

  const problems = profileProblems(draft);
  const create = useTutorMutation(
    async (_: void, key) =>
      createProfile(
        {
          countryCode,
          adultConfirmed: true,
          ...(draft.headline.trim() ? { headline: draft.headline.trim() } : {}),
          ...(draft.bio.trim() ? { bio: draft.bio.trim() } : {}),
          ...(yearsOf(draft) !== undefined ? { yearsExperience: yearsOf(draft) } : {}),
        },
        key,
      ),
    async (profile) => {
      queryClient.setQueryData(tk.profile, profile);
      await queryClient.invalidateQueries({ queryKey: tk.capabilities });
    },
  );
  const server = create.isError ? fieldErrors(create.error) : {};

  return (
    <div className="flex flex-col gap-6">
      <PageHeader icon={GraduationCapIcon} title={t("create.title")} description={t("create.intro")} />
      <Card>
        <CardContent>
          <form
            noValidate
            className="flex flex-col gap-4"
            onSubmit={(event) => {
              event.preventDefault();
              setShowErrors(true);
              if (!adult || Object.keys(problems).length > 0 || !countryCode) return;
              create.mutate();
            }}
          >
            <FormField label={t("create.country")} hint={t("create.countryHint")}>
              {(props) => <Input {...props} value={regionName(countryCode, locale)} readOnly />}
            </FormField>
            <FormField
              label={t("details.headline")}
              hint={t("details.headlineHint", { count: draft.headline.trim().length, max: LIMITS.headline })}
              error={showErrors && problems.headline ? t(`profileProblem.${problems.headline}`) : (server.headline ?? null)}
            >
              {(props) => <Input {...props} value={draft.headline} onChange={(e) => setDraft({ ...draft, headline: e.target.value })} />}
            </FormField>
            <FormField
              label={t("details.bio")}
              hint={t("details.bioHint", { count: draft.bio.trim().length, max: LIMITS.bio })}
              error={showErrors && problems.bio ? t(`profileProblem.${problems.bio}`) : (server.bio ?? null)}
            >
              {(props) => <Textarea {...props} rows={5} value={draft.bio} onChange={(e) => setDraft({ ...draft, bio: e.target.value })} />}
            </FormField>
            <FormField
              label={t("details.years")}
              hint={t("details.yearsHint")}
              error={showErrors && problems.years ? t(`profileProblem.${problems.years}`) : (server.yearsExperience ?? null)}
            >
              {(props) => <Input {...props} inputMode="numeric" className="max-w-40" value={draft.years} onChange={(e) => setDraft({ ...draft, years: e.target.value })} />}
            </FormField>
            <div className="flex flex-col gap-1.5">
              <label htmlFor={adultId} className="flex min-h-11 items-start gap-3 text-sm font-medium">
                <input id={adultId} type="checkbox" className="mt-0.5 size-5 shrink-0 accent-primary" checked={adult} onChange={(e) => setAdult(e.target.checked)} data-testid="tutor-adult" />
                <span>
                  {t("create.adult")}
                  <span className="block font-normal text-muted-foreground">{t("create.adultHint")}</span>
                </span>
              </label>
              {showErrors && !adult ? (
                <p role="alert" className="text-sm font-medium text-destructive">
                  {t("create.adultRequired")}
                </p>
              ) : null}
            </div>
            {create.isError ? <InlineProblem error={create.error} fallback={t("saveFailed")} /> : null}
            <div>
              <Button type="submit" disabled={create.isPending}>
                {create.isPending ? <Loader2Icon className="size-4 animate-spin" aria-hidden /> : null}
                {t("create.submit")}
              </Button>
            </div>
          </form>
        </CardContent>
      </Card>
    </div>
  );
}
