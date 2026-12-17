"use client";

import { LogOutIcon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { Button } from "@/components/ui/button";
import { useSignOut } from "@/components/use-sign-out";

export function SignOutButton() {
  const t = useTranslations("auth");
  const locale = useLocale();
  const { pending, signOut, dialog } = useSignOut(locale);
  return (
    <>
      <Button size="lg" variant="outline" disabled={pending} onClick={signOut}>
        <LogOutIcon className="size-4" aria-hidden />
        {t("signOut")}
      </Button>
      {dialog}
    </>
  );
}
