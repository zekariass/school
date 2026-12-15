"use client";

import { useQueryClient } from "@tanstack/react-query";
import { ArrowLeftIcon, KeyRoundIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { toast } from "sonner";
import { Button } from "@/components/ui/button";
import { Card, CardContent } from "@/components/ui/card";
import { Link, useRouter } from "@/i18n/navigation";
import { ChangePasswordForm } from "./change-password-form";

/** The account's password page: set a first password (no current one asked) or change it. */
export function PasswordView({ hasPassword }: { hasPassword: boolean }) {
  const t = useTranslations("account.password");
  const queryClient = useQueryClient();
  const router = useRouter();
  return (
    <div className="flex flex-col gap-6">
      <div>
        <Button asChild variant="ghost" className="-ms-3">
          <Link href="/account">
            <ArrowLeftIcon aria-hidden />
            {t("back")}
          </Link>
        </Button>
        <h1 className="mt-2 flex items-center gap-3 text-2xl font-bold">
          <span aria-hidden className="grid size-10 place-items-center rounded-xl bg-accent">
            <KeyRoundIcon className="size-5 text-primary" />
          </span>
          {hasPassword ? t("changeTitle") : t("setTitle")}
        </h1>
        <p className="mt-1 text-muted-foreground">{hasPassword ? t("changeBody") : t("setBody")}</p>
      </div>
      <Card>
        <CardContent>
          <ChangePasswordForm
            hasPassword={hasPassword}
            submitLabel={hasPassword ? t("changeSubmit") : t("setSubmit")}
            onDone={() => {
              toast.success(hasPassword ? t("changed") : t("set"));
              void queryClient.invalidateQueries({ queryKey: ["me"] });
              router.push("/account");
              router.refresh();
            }}
            secondary={
              <Button asChild variant="ghost">
                <Link href="/account">{t("cancel")}</Link>
              </Button>
            }
          />
        </CardContent>
      </Card>
    </div>
  );
}
