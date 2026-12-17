"use client";

import { useQuery } from "@tanstack/react-query";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { ErrorNotice, LoadingRows } from "@/components/console/states";
import { ProfileView } from "@/components/tutor-directory/profile-view";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { errorMessage } from "@/lib/console/errors";
import { HIDDEN_REASONS } from "@/lib/tutor-directory/types";
import { TUTOR_GC_MS, fetchPreview, tk } from "@/lib/tutors/queries";

/**
 * The tutor's own listing as families would see it, with whether the API says it is in the directory and, if not, why.
 * It is asked for only when the tutor opens it.
 */
export function DirectoryPreviewCard({ initiallyOpen = false }: { initiallyOpen?: boolean }) {
  const t = useTranslations("tutors.preview");
  const [open, setOpen] = useState(initiallyOpen);
  const preview = useQuery({ queryKey: tk.preview, queryFn: fetchPreview, enabled: open, gcTime: TUTOR_GC_MS, retry: false });
  const data = preview.data;
  const reasons = (data?.hiddenReasons ?? []).filter((reason) => HIDDEN_REASONS.includes(reason));
  // The preview's profile is the public shape, which says "verified" for everybody: the reasons say whether that is so.
  const verified = !reasons.includes("NOT_VERIFIED") && !reasons.includes("SUSPENDED");

  return (
    <Card>
      <CardHeader>
        <CardTitle>{t("title")}</CardTitle>
        <CardDescription>{t("hint")}</CardDescription>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        <div>
          <Button type="button" variant="outline" aria-expanded={open} onClick={() => setOpen((value) => !value)}>
            {open ? t("hide") : t("show")}
          </Button>
        </div>
        {open && preview.isError ? <ErrorNotice message={errorMessage(preview.error, t("loadFailed"))} onRetry={() => void preview.refetch()} /> : null}
        {open && !data && !preview.isError ? <LoadingRows rows={3} /> : null}
        {open && data ? (
          <>
            <div role="status" className="flex flex-col gap-1 text-sm font-medium" data-testid="tutor-directory-visibility">
              <p>{data.visible ? t("visible") : t("hidden")}</p>
              {data.listingMode === "FREE" ? (
                <p className="font-normal text-muted-foreground" data-testid="tutor-listing-free">
                  {t("listingFree")}
                </p>
              ) : null}
              {reasons.length > 0 ? (
                <ul className="list-disc ps-5 font-normal text-muted-foreground">
                  {reasons.map((reason) => (
                    <li key={reason}>{t(`reason.${reason}`)}</li>
                  ))}
                </ul>
              ) : null}
            </div>
            {data.profile ? <ProfileView profile={data.profile} heading="h3" showVerified={verified} /> : null}
          </>
        ) : null}
      </CardContent>
    </Card>
  );
}
