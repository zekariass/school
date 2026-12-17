"use client";

import { useTranslations } from "next-intl";
import { useState } from "react";
import { ConfirmDialog } from "@/components/school/confirm-dialog";
import { signOut as endSession } from "@/lib/sign-out";

/**
 * Sign-out for a button or a menu. When a running exam of this tab still has answers that could not be sent, the person is
 * asked here, in the app, before the session is ended; `dialog` must be rendered where it stays on screen.
 */
export function useSignOut(locale: string) {
  const t = useTranslations("family.exams.signOut");
  const [pending, setPending] = useState(false);
  const [answer, setAnswer] = useState<((go: boolean) => void) | null>(null);

  const signOut = () => {
    setPending(true);
    void endSession(locale, () => new Promise<boolean>((resolve) => setAnswer(() => resolve))).then((left) => {
      if (!left) setPending(false);
    });
  };
  const reply = (go: boolean) => {
    answer?.(go);
    setAnswer(null);
  };

  return {
    pending,
    signOut,
    dialog: answer ? (
      <ConfirmDialog title={t("title")} description={t("body")} confirmLabel={t("confirm")} onConfirm={() => reply(true)} onClose={() => reply(false)} />
    ) : null,
  };
}
