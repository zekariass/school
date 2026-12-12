"use client";

import { useMutation } from "@tanstack/react-query";
import { EyeIcon, EyeOffIcon, MapPinIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useCallback, useEffect, useState } from "react";
import { Button } from "@/components/ui/button";
import { useProblemText } from "@/components/tutors/shared";
import { readFamilyVenue, readTutorVenue } from "@/lib/groups/queries";
import { shownForMs, toShownVenue, venueReadOptions, type ShownVenue } from "@/lib/groups/venue";

export type VenueTarget = { kind: "family"; placeId: string } | { kind: "tutor"; sectionId: string };

/**
 * "Show the place": the one place the venue of a home class is read, and only when the person presses the button. The read goes through a
 * mutation of `venueReadOptions` (`gcTime: 0`, never a query), the answer is copied into this component's own state and the mutation is
 * reset at once, so **nothing keeps it**: not the query cache, not storage, an address bar, the document title, a toast or a log. It leaves
 * the screen when the person hides it, after two minutes (or when its reading window closes sooner), when the page is left (`pagehide`) or
 * put away (`visibilitychange` to hidden) and when this component goes; it is never printed (`print:hidden`). `shown` (the starting state) is
 * for tests only.
 */
export function VenueReveal({ target, shown: initial }: { target: VenueTarget; shown?: ShownVenue }) {
  const t = useTranslations("groupClasses.home.venue");
  const problemText = useProblemText();
  const [shown, setShown] = useState<ShownVenue | null>(initial ?? null);
  const read = useMutation(venueReadOptions(() => (target.kind === "tutor" ? readTutorVenue(target.sectionId) : readFamilyVenue(target.placeId))));
  const hide = useCallback(() => setShown(null), []);

  useEffect(() => {
    if (!shown) return;
    const timer = window.setTimeout(hide, shownForMs(shown.readableUntil, Date.now()));
    // Put away (another tab, the screen locked, the app in the background) is as good as left: the venue goes.
    const onVisibility = () => {
      if (document.visibilityState === "hidden") hide();
    };
    window.addEventListener("pagehide", hide);
    document.addEventListener("visibilitychange", onVisibility);
    return () => {
      window.clearTimeout(timer);
      window.removeEventListener("pagehide", hide);
      document.removeEventListener("visibilitychange", onVisibility);
    };
  }, [shown, hide]);

  const show = () => {
    read.mutate(undefined, {
      onSuccess: (answer) => {
        setShown(toShownVenue(answer));
        // The mutation's own copy of the answer is dropped now: only this component's state holds it.
        read.reset();
      },
    });
  };

  return (
    <section aria-label={t("title")} className="flex flex-col gap-3 rounded-3xl border bg-card p-5" data-testid="venue-reveal" data-shown={shown ? "yes" : "no"}>
      <h2 className="flex items-center gap-2 text-lg font-semibold">
        <MapPinIcon className="size-5 text-primary" aria-hidden />
        {t("title")}
      </h2>
      {shown ? (
        <div className="flex flex-col gap-2 print:hidden" role="region" aria-live="polite" aria-label={t("shownLabel")}>
          <p className="rounded-2xl bg-muted p-4 text-base font-medium break-words whitespace-pre-wrap" data-testid="venue-text">
            {shown.venue}
          </p>
          <p className="text-sm text-muted-foreground">{t("shownNote")}</p>
          <Button type="button" variant="outline" className="min-h-11 self-start" onClick={hide} data-testid="venue-hide">
            <EyeOffIcon aria-hidden />
            {t("hide")}
          </Button>
        </div>
      ) : (
        <>
          <p className="text-sm text-muted-foreground">{target.kind === "tutor" ? t("hiddenTutor") : t("hiddenFamily")}</p>
          <Button type="button" className="min-h-11 self-start" disabled={read.isPending} onClick={show} data-testid="venue-show">
            <EyeIcon aria-hidden />
            {read.isPending ? t("showing") : t("show")}
          </Button>
        </>
      )}
      {read.isError ? (
        <p role="alert" className="text-sm font-medium text-destructive" data-testid="venue-problem">
          {problemText(read.error, t("failed"))}
        </p>
      ) : null}
    </section>
  );
}
