"use client";

import { useMutation, useQuery } from "@tanstack/react-query";
import { ShieldCheckIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { ErrorNotice, LoadingRows } from "@/components/console/states";
import { useProblemText } from "@/components/tutors/shared";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { LESSONS_GC_MS, acceptFamilyNotice, fetchFamilyNotice, lk } from "@/lib/lessons/queries";

/**
 * The family notice (the lesson's audio and video pass through a third-party provider): shown when the hold answered 409
 * `tutoring.family_notice_required`, read from `GET /tutoring/family-notice` (the version in force for the person's country, in
 * their language) and accepted with `POST /tutoring/family-notice/accept` for that exact version. The text is plain text.
 * `onAccepted` runs once the API took the acceptance: the page then asks for the hold again (a new request after a refusal,
 * so a new `Idempotency-Key`; the same key is reused only when a lost answer is retried).
 */
export function FamilyNoticeStep({ onAccepted }: { onAccepted: () => void }) {
  const t = useTranslations("lessons.notice");
  const problemText = useProblemText();
  const notice = useQuery({ queryKey: lk.notice, queryFn: fetchFamilyNotice, gcTime: LESSONS_GC_MS, staleTime: 0, refetchOnWindowFocus: false, retry: false });
  const accept = useMutation({
    gcTime: 0,
    mutationFn: (versionId: string) => acceptFamilyNotice(versionId),
    onSuccess: () => onAccepted(),
  });

  if (notice.isPending) return <LoadingRows rows={2} />;
  if (notice.isError || !notice.data) return <ErrorNotice message={problemText(notice.error, t("loadFailed"))} onRetry={() => void notice.refetch()} />;
  const data = notice.data;

  return (
    <Card data-testid="family-notice" role="region" aria-label={t("title")}>
      <CardHeader>
        <CardTitle className="flex items-center gap-2">
          <ShieldCheckIcon className="size-5 text-primary" aria-hidden />
          {data.title ?? t("title")}
        </CardTitle>
        <CardDescription>{t("lead")}</CardDescription>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        <div className="max-h-72 overflow-y-auto rounded-2xl bg-muted/50 p-4 text-sm leading-relaxed whitespace-pre-wrap" tabIndex={0} aria-label={t("textLabel")}>
          {data.content}
        </div>
        {data.versionLabel ? <p className="text-xs text-muted-foreground">{t("version", { version: data.versionLabel })}</p> : null}
        {accept.isError ? (
          <p role="alert" className="rounded-xl bg-destructive/10 p-3 text-sm font-medium text-destructive">
            {problemText(accept.error, t("acceptFailed"))}
          </p>
        ) : null}
        <Button type="button" className="min-h-12 self-start" disabled={accept.isPending || !data.versionId} onClick={() => data.versionId && accept.mutate(data.versionId)} data-testid="notice-accept">
          {accept.isPending ? t("accepting") : t("accept")}
        </Button>
      </CardContent>
    </Card>
  );
}
