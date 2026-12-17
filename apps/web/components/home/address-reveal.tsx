"use client";

import { useMutation } from "@tanstack/react-query";
import { EyeIcon, EyeOffIcon, MapPinIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useCallback, useEffect, useState } from "react";
import { Button } from "@/components/ui/button";
import { addressReadOptions, shownForMs, toShown, type ShownAddress } from "@/lib/home/address";
import { readFamilyAddress, readTutorAddress } from "@/lib/home/queries";
import { homeProblemOf } from "@/lib/home/rules";
import { useHomeProblemText } from "./hooks";

/**
 * "Show the address": the one place the home address is read, and only when the person presses the button. The read goes through
 * a mutation of `addressReadOptions` (`gcTime: 0`, never a query), the answer is copied into this component's own state and the
 * mutation is reset at once, so **nothing keeps it**: not the query cache, not storage, an address bar, the document title, a
 * toast or a log. It leaves the screen when the person hides it, after two minutes (or when its reading window closes sooner),
 * when the page is left (`pagehide`) or put away (`visibilitychange` to hidden) and when this component goes; it is never printed (`print:hidden`). The tutor also reads the requesting adult's given
 * name here, and nowhere else. `shown` (the starting state) is for tests only.
 */
export function AddressReveal({ requestId, role, shown: initial }: { requestId: string; role: "family" | "tutor"; shown?: ShownAddress }) {
  const t = useTranslations("home.address");
  const problemText = useHomeProblemText();
  const [shown, setShown] = useState<ShownAddress | null>(initial ?? null);
  const read = useMutation(addressReadOptions(() => (role === "tutor" ? readTutorAddress(requestId) : readFamilyAddress(requestId))));
  const hide = useCallback(() => setShown(null), []);

  useEffect(() => {
    if (!shown) return;
    const timer = window.setTimeout(hide, shownForMs(shown.readableUntil, Date.now()));
    // Put away (another tab, the screen locked, the app in the background) is as good as left: the address goes.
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
        setShown(toShown(answer));
        // The mutation's own copy of the answer is dropped now: only this component's state holds it.
        read.reset();
      },
    });
  };

  return (
    <section aria-label={t("title")} className="flex flex-col gap-3 rounded-3xl border bg-card p-5" data-testid="address-reveal" data-shown={shown ? "yes" : "no"}>
      <h2 className="flex items-center gap-2 text-lg font-semibold">
        <MapPinIcon className="size-5 text-primary" aria-hidden />
        {t("title")}
      </h2>
      {shown ? (
        <div className="flex flex-col gap-2 print:hidden" role="region" aria-live="polite" aria-label={t("shownLabel")}>
          {shown.requesterName ? (
            <p className="text-sm" data-testid="address-requester">
              {t("requestedBy", { name: shown.requesterName })}
            </p>
          ) : null}
          <p className="rounded-2xl bg-muted p-4 text-base font-medium break-words whitespace-pre-wrap" data-testid="address-text">
            {shown.address}
          </p>
          <p className="text-sm text-muted-foreground">{t("shownNote")}</p>
          <Button type="button" variant="outline" className="min-h-11 self-start" onClick={hide} data-testid="address-hide">
            <EyeOffIcon aria-hidden />
            {t("hide")}
          </Button>
        </div>
      ) : (
        <>
          <p className="text-sm text-muted-foreground">{role === "tutor" ? t("hiddenTutor") : t("hiddenFamily")}</p>
          <Button type="button" className="min-h-11 self-start" disabled={read.isPending} onClick={show} data-testid="address-show">
            <EyeIcon aria-hidden />
            {read.isPending ? t("showing") : t("show")}
          </Button>
        </>
      )}
      {read.isError ? (
        <p role="alert" className="text-sm font-medium text-destructive" data-testid={`address-problem-${homeProblemOf(read.error)}`}>
          {problemText(read.error, t("failed"))}
        </p>
      ) : null}
    </section>
  );
}
