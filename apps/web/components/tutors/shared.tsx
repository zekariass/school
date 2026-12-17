"use client";

import { useMutation, useQueryClient } from "@tanstack/react-query";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { Badge } from "@/components/ui/badge";
import { ApiRequestError } from "@/lib/api-error";
import { createAttemptTracker } from "@/lib/console/idempotency";
import { errorMessage } from "@/lib/console/errors";
import { tk } from "@/lib/tutors/queries";
import { REASON_CODES, type TutorProfile } from "@/lib/tutors/types";
import { knownOr, type Tone } from "@/lib/tutors/view";

/** A small status label: the colour follows the tone, the meaning is always in the words too. */
export function ToneBadge({ tone, children, testId }: { tone: Tone; children: React.ReactNode; testId?: string }) {
  return (
    <Badge data-testid={testId} variant={tone === "good" ? "default" : tone === "bad" ? "destructive" : "secondary"}>
      {children}
    </Badge>
  );
}

/** The API's own sentence for a failed call, with the wait it asked for on a 429 (never a sentence the app invented). */
export function useProblemText(): (error: unknown, fallback: string) => string {
  const t = useTranslations("console");
  return (error, fallback) => {
    const wait = error instanceof ApiRequestError && error.status === 429 ? error.retryAfter : undefined;
    return `${errorMessage(error, fallback)}${wait ? ` ${t("retryAfter", { seconds: wait })}` : ""}`;
  };
}

/**
 * A mutation of a form (the tutor's side, and a family's "My children"). It is dropped from memory at once (`gcTime: 0`) and
 * never toasts. `vars` is the request (its content decides the action): the `Idempotency-Key` stays the same only while the
 * same request is retried after a failure that may have reached the server, and is renewed when the request changes, when the
 * API answered with a refusal and after a success.
 */
export function useTutorMutation<V, D>(run: (vars: V, idempotencyKey: string) => Promise<D>, onSuccess?: (data: D, vars: V) => void | Promise<void>) {
  const [attempt] = useState(() => createAttemptTracker());
  return useMutation({
    gcTime: 0,
    mutationFn: (vars: V) => run(vars, attempt.begin(JSON.stringify(vars ?? null))),
    onError: (error) => attempt.failed(error instanceof ApiRequestError ? error.status : undefined),
    onSuccess: async (data, vars) => {
      attempt.succeeded();
      await onSuccess?.(data, vars);
    },
  });
}

/** After a change of the profile: keep the answer, and ask again for what a change can move (verification, capabilities). */
export function useApplyProfile() {
  const queryClient = useQueryClient();
  return async (profile: TutorProfile) => {
    queryClient.setQueryData(tk.profile, profile);
    await Promise.all([
      queryClient.invalidateQueries({ queryKey: tk.verification }),
      queryClient.invalidateQueries({ queryKey: tk.capabilities }),
      queryClient.invalidateQueries({ queryKey: tk.preview }),
    ]);
  };
}

/** After a change that has no answer to keep (a removal): ask again for the profile and what it can move. */
export function useRefreshProfile() {
  const queryClient = useQueryClient();
  return async () => {
    await Promise.all([
      queryClient.invalidateQueries({ queryKey: tk.profile }),
      queryClient.invalidateQueries({ queryKey: tk.verification }),
      queryClient.invalidateQueries({ queryKey: tk.capabilities }),
    ]);
  };
}

/** One sentence from the API's reason code (a code, never text). */
export function ReasonLine({ code }: { code: string | undefined }) {
  const t = useTranslations("tutors");
  if (!code) return null;
  const known = knownOr(code, REASON_CODES, "OTHER");
  return (
    <p className="text-sm text-muted-foreground" data-testid="tutor-reason">
      {t("verification.reasonLabel")}: {t(`reasonSentence.${known}`)}
    </p>
  );
}

export function SavedNote({ show }: { show: boolean }) {
  const t = useTranslations("tutors");
  return show ? (
    <p role="status" className="text-sm font-medium text-muted-foreground">
      {t("saved")}
    </p>
  ) : null;
}

export function InlineProblem({ error, fallback }: { error: unknown; fallback: string }) {
  const text = useProblemText();
  return (
    <p role="alert" className="rounded-xl bg-destructive/10 p-3 text-sm font-medium text-destructive">
      {text(error, fallback)}
    </p>
  );
}
