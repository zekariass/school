"use client";

import { useMutation } from "@tanstack/react-query";
import { useLocale, useTranslations } from "next-intl";
import { useState } from "react";
import { PASSWORD_MIN } from "@school/validation/constants";
import {
  checkPasswordChange,
  hasPasswordErrors,
  passwordProblemField,
  type PasswordChangeErrors,
} from "@school/validation/password";
import { PasswordInput } from "@/components/auth/password-input";
import { FormField } from "@/components/console/form-field";
import { Button } from "@/components/ui/button";
import { getBrowserApi } from "@/lib/api-client";
import { ApiRequestError, ensureOk } from "@/lib/api-error";

/** Where "Sign in again" returns to when a first password needs a fresh sign-in (`auth.reauthentication_required`). */
function signInAgainHref(locale: string): string {
  return `/${locale}/sign-in?next=${encodeURIComponent(`/${locale}/account/password`)}`;
}

/**
 * Sets a first password or changes the current one (`PUT /me/password`). The API signs out the person's other sessions and
 * keeps this one. The passwords live only in this form's state: never in a URL, storage, the query cache (the mutation has
 * `gcTime: 0` and no `Idempotency-Key`), a toast or a log. Local checks mirror the API's minimum; the API decides the rest
 * and its sentence is shown beside the field it concerns.
 */
export function ChangePasswordForm({
  hasPassword,
  submitLabel,
  onDone,
  secondary,
}: {
  /** `GET /me.hasPassword`: without one, no current password is asked. */
  hasPassword: boolean;
  submitLabel: string;
  onDone: () => void;
  /** A second action beside the submit button (cancel or sign out). */
  secondary?: React.ReactNode;
}) {
  const t = useTranslations("account.password");
  const locale = useLocale();
  const [current, setCurrent] = useState("");
  const [next, setNext] = useState("");
  const [confirm, setConfirm] = useState("");
  const [local, setLocal] = useState<PasswordChangeErrors>({});

  const change = useMutation({
    gcTime: 0,
    mutationFn: async (body: { currentPassword?: string; newPassword: string }) =>
      ensureOk(await getBrowserApi().PUT("/api/v1/me/password", { body })),
    onSuccess: () => {
      setCurrent("");
      setNext("");
      setConfirm("");
      onDone();
    },
  });

  const problem = change.error instanceof ApiRequestError ? change.error.problem : undefined;
  const problemField = passwordProblemField(problem?.code);
  const problemText = change.isError ? (problem?.detail ?? problem?.title ?? t("failed")) : null;
  const needsSignIn = problem?.code === "auth.reauthentication_required";

  function submit(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const errors = checkPasswordChange({ current, next, confirm, needsCurrent: hasPassword });
    setLocal(errors);
    if (hasPasswordErrors(errors)) return;
    change.mutate(hasPassword ? { currentPassword: current, newPassword: next } : { newPassword: next });
  }

  const errorOf = (field: "current" | "next" | "confirm"): string | null => {
    const reason = local[field];
    if (reason) return t(`errors.${reason}`, { min: PASSWORD_MIN });
    return problemField === field ? problemText : null;
  };

  return (
    <form onSubmit={submit} noValidate className="flex flex-col gap-5">
      {hasPassword ? (
        <FormField label={t("current")} error={errorOf("current")}>
          {(props) => (
            <PasswordInput
              {...props}
              name="current-password"
              autoComplete="current-password"
              maxLength={128}
              value={current}
              disabled={change.isPending}
              onChange={(e) => setCurrent(e.target.value)}
            />
          )}
        </FormField>
      ) : null}
      <FormField label={t("new")} hint={t("rules", { min: PASSWORD_MIN })} error={errorOf("next")}>
        {(props) => (
          <PasswordInput
            {...props}
            name="new-password"
            autoComplete="new-password"
            maxLength={128}
            value={next}
            disabled={change.isPending}
            onChange={(e) => setNext(e.target.value)}
          />
        )}
      </FormField>
      <FormField label={t("confirm")} error={errorOf("confirm")}>
        {(props) => (
          <PasswordInput
            {...props}
            name="confirm-password"
            autoComplete="new-password"
            maxLength={128}
            value={confirm}
            disabled={change.isPending}
            onChange={(e) => setConfirm(e.target.value)}
          />
        )}
      </FormField>

      <div aria-live="polite" className="empty:hidden">
        {problemText && !problemField ? (
          <div role="alert" className="flex flex-col items-start gap-2 rounded-xl bg-destructive/10 p-3 text-sm font-medium text-destructive">
            <p>{problemText}</p>
            {needsSignIn ? (
              <Button
                type="button"
                variant="outline"
                size="sm"
                onClick={async () => {
                  try {
                    await fetch("/api/auth/logout", { method: "POST", credentials: "same-origin" });
                  } catch {
                    // Offline: still go to sign-in; the cookies expire on their own.
                  }
                  window.location.assign(signInAgainHref(locale));
                }}
              >
                {t("signInAgain")}
              </Button>
            ) : null}
          </div>
        ) : null}
      </div>

      <div className="flex flex-wrap items-center gap-3">
        <Button type="submit" size="lg" disabled={change.isPending}>
          {change.isPending ? t("saving") : submitLabel}
        </Button>
        {secondary}
      </div>
    </form>
  );
}
