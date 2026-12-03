"use client";

import { XIcon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useState } from "react";
import { FormField } from "@/components/console/form-field";
import { AreaPicker, type AreaStep } from "@/components/tutor-directory/area-picker";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Input } from "@/components/ui/input";
import { replaceLocations } from "@/lib/tutors/queries";
import {
  TEACHING_LIMITS,
  addPlace,
  makePrimary,
  neighbourhoodTooLong,
  placesBody,
  placesDraft,
  removePlace,
  type PlaceProblem,
} from "@/lib/tutors/teaching";
import type { TutorProfile } from "@/lib/tutors/types";
import { InlineProblem, SavedNote, useApplyProfile, useTutorMutation } from "./shared";

/**
 * The areas where the tutor teaches: at most five, chosen from the API's list, with an optional neighbourhood name.
 * Never an address. A changed neighbourhood name is read by families, so the API sends a listed profile back to review.
 */
export function PlacesCard({ profile }: { profile: TutorProfile }) {
  const t = useTranslations("tutors.teaching.places");
  const tutors = useTranslations("tutors");
  const locale = useLocale();
  const apply = useApplyProfile();
  const saved = placesDraft(profile.locations, locale);
  const [list, setList] = useState(saved);
  const [path, setPath] = useState<AreaStep[]>([]);
  const [problem, setProblem] = useState<PlaceProblem | null>(null);
  const changed = JSON.stringify(placesBody(list)) !== JSON.stringify(placesBody(saved));
  const invalid = list.some(neighbourhoodTooLong);
  const save = useTutorMutation(async () => replaceLocations(placesBody(list)), async (next) => {
    await apply(next);
    setList(placesDraft(next.locations, locale));
  });

  function add() {
    const chosen = path.at(-1);
    if (!chosen) return;
    const result = addPlace(list, chosen.id, path.map((step) => step.label));
    setProblem(result.problem ?? null);
    if (!result.problem) {
      setList(result.list);
      setPath([]);
    }
  }

  return (
    <Card>
      <CardHeader>
        <CardTitle>{t("title")}</CardTitle>
        <CardDescription>{t("hint", { max: TEACHING_LIMITS.places })}</CardDescription>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        {list.length === 0 ? (
          <p className="text-sm text-muted-foreground">{t("empty")}</p>
        ) : (
          <ul className="flex flex-col gap-3" data-testid="tutor-places">
            {list.map((place) => (
              <li key={place.areaId} className="flex flex-col gap-2 rounded-2xl border p-3">
                <div className="flex items-start justify-between gap-2">
                  <p className="font-medium break-words">{place.label}</p>
                  <Button type="button" variant="ghost" size="icon" aria-label={t("remove", { name: place.label })} onClick={() => setList(removePlace(list, place.areaId))}>
                    <XIcon className="size-4" aria-hidden />
                  </Button>
                </div>
                <FormField label={t("neighbourhood")} error={neighbourhoodTooLong(place) ? t("neighbourhoodLong", { max: TEACHING_LIMITS.neighbourhood }) : null}>
                  {(props) => (
                    <Input
                      {...props}
                      value={place.neighbourhood}
                      onChange={(e) => setList(list.map((p) => (p.areaId === place.areaId ? { ...p, neighbourhood: e.target.value } : p)))}
                    />
                  )}
                </FormField>
                <label className="flex min-h-11 items-center gap-3 text-sm font-medium">
                  <input type="radio" name="tutor-main-place" className="size-5 accent-primary" checked={place.primary} onChange={() => setList(makePrimary(list, place.areaId))} />
                  {t("main")}
                </label>
              </li>
            ))}
          </ul>
        )}

        {list.length < TEACHING_LIMITS.places ? (
          <div className="flex flex-col gap-3">
            <div className="grid gap-3 sm:grid-cols-2">
              <AreaPicker path={path} onChange={setPath} noneLabel={t("choose")} />
            </div>
            <div>
              <Button type="button" variant="outline" disabled={path.length === 0} onClick={add}>
                {t("add")}
              </Button>
            </div>
          </div>
        ) : null}
        {problem ? (
          <p role="alert" className="text-sm font-medium text-destructive">
            {t(`problem.${problem}`)}
          </p>
        ) : null}
        <p className="text-sm text-muted-foreground">{t("reviewNote")}</p>
        {save.isError ? <InlineProblem error={save.error} fallback={tutors("saveFailed")} /> : null}
        <div className="flex flex-wrap items-center gap-3">
          <Button type="button" disabled={!changed || invalid || save.isPending} onClick={() => save.mutate()}>
            {t("save")}
          </Button>
          <SavedNote show={save.isSuccess && !changed} />
        </div>
      </CardContent>
    </Card>
  );
}
