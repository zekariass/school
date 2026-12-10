"use client";

import { useQuery, useQueryClient } from "@tanstack/react-query";
import { Loader2Icon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { ErrorNotice, LoadingRows } from "@/components/console/states";
import { NoticeCard } from "@/components/tutor-inquiries/notice-card";
import { Button } from "@/components/ui/button";
import { TUTOR_GC_MS } from "@/lib/tutors/queries";
import { tik } from "@/lib/tutor-inquiries/keys";
import { acceptTutorTerms, fetchTutorTerms } from "@/lib/tutor-inquiries/queries";
import type { TutorTerms } from "@/lib/tutor-inquiries/types";
import { InlineProblem, useProblemText, useTutorMutation } from "./shared";

/** The tutor terms in force (one query for every screen that needs them): memory only, a few minutes. */
function useTutorTerms() {
  return useQuery({ queryKey: tik.terms, queryFn: fetchTutorTerms, gcTime: TUTOR_GC_MS, staleTime: 60_000, retry: false });
}

/**
 * The tutor terms (M27 part A, `GET/POST /tutors/me/terms`): the tutor accepts the version in force before the listing is
 * submitted or paid for, and again after a version that asks for it. This component wraps the buttons that need it and shows
 * a sentence instead of them until the API answers `accepted`; the terms themselves and the one accept button are in
 * `TermsCard`, drawn once on the page. When the country has no terms the API's own sentence is shown and the buttons stay
 * hidden. The API checks again on every submit.
 */
export function TermsGate({ children }: { children: React.ReactNode }) {
  const t = useTranslations("tutors.terms");
  const problemText = useProblemText();
  const terms = useTutorTerms();

  if (terms.isError) return <ErrorNotice message={problemText(terms.error, t("loadFailed"))} onRetry={() => void terms.refetch()} />;
  if (!terms.data) return <LoadingRows rows={2} />;
  if (!terms.data.accepted) {
    return (
      <p role="status" className="text-sm font-medium" data-testid="terms-needed">
        {t("needed")}
      </p>
    );
  }
  return <>{children}</>;
}

/**
 * The terms text and the acceptance, drawn once on the page that has the gated buttons: the API's text (marked as a draft when
 * the API says so, in the language the API sent it in), one box and one button while they are not accepted, and the accepted
 * text to read again afterwards. The tick belongs to the version shown: when the version changes the box starts again.
 */
export function TermsCard() {
  const t = useTranslations("tutors.terms");
  const terms = useTutorTerms();
  if (!terms.data) return null;
  if (!terms.data.accepted) return <AcceptTerms key={terms.data.versionId} terms={terms.data} />;
  return (
    <details className="rounded-xl border p-3 text-sm" data-testid="terms-accepted">
      <summary className="min-h-6 cursor-pointer font-medium">{t("accepted")}</summary>
      <div className="mt-3">
        <NoticeCard title={terms.data.title} content={terms.data.content} versionLabel={terms.data.versionLabel} lang={terms.data.languageCode} testId="terms-text" />
      </div>
    </details>
  );
}

function AcceptTerms({ terms }: { terms: TutorTerms }) {
  const t = useTranslations("tutors.terms");
  const queryClient = useQueryClient();
  const [read, setRead] = useState(false);
  const accept = useTutorMutation(
    () => acceptTutorTerms(terms.versionId),
    (next) => {
      queryClient.setQueryData(tik.terms, next);
    },
  );

  return (
    <section aria-label={t("title")} className="flex flex-col gap-3" data-testid="terms-gate">
      <NoticeCard title={terms.title} content={terms.content} versionLabel={terms.versionLabel} lang={terms.languageCode} scroll testId="terms-text" />
      <label className="flex min-h-11 cursor-pointer items-start gap-3 rounded-xl border px-3 py-2.5">
        <input type="checkbox" checked={read} onChange={(event) => setRead(event.target.checked)} className="mt-0.5 size-5 shrink-0 accent-primary" data-testid="terms-read" />
        <span className="text-sm">{t("read")}</span>
      </label>
      {accept.isError ? <InlineProblem error={accept.error} fallback={t("acceptFailed")} /> : null}
      <div>
        <Button type="button" disabled={!read || accept.isPending} onClick={() => accept.mutate(undefined)} data-testid="terms-accept">
          {accept.isPending ? <Loader2Icon className="size-4 motion-safe:animate-spin" aria-hidden /> : null}
          {t("accept")}
        </Button>
      </div>
    </section>
  );
}
