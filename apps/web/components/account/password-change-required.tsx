"use client";

import { KeyRoundIcon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useState } from "react";
import { AuthCardTitle } from "@/components/auth/auth-card-title";
import { AuthStage } from "@/components/auth/auth-stage";
import { SiteHeader } from "@/components/site-header";
import { Button } from "@/components/ui/button";
import { Card, CardContent } from "@/components/ui/card";
import { signOut } from "@/lib/sign-out";
import { ChangePasswordForm } from "./change-password-form";

/**
 * Shown by the signed-in layout instead of the page while `GET /me.mustChangePassword` is true: an administrator chose this
 * person's password (U-13) and they must choose their own before anything else. The address stays the page they asked for,
 * so a reload after the change opens it. While the platform enforces it (`school.auth.password.enforce-must-change`), the API
 * refuses every other call anyway; this screen is what makes that a step instead of a wall of errors. Signing out is always
 * offered.
 */
export function PasswordChangeRequired() {
  const t = useTranslations("account.password");
  const locale = useLocale();
  const [leaving, setLeaving] = useState(false);
  return (
    <>
      <SiteHeader fluid />
      <AuthStage>
        <Card className="w-full max-w-md shadow-md">
          <AuthCardTitle icon={KeyRoundIcon} title={t("requiredTitle")} description={t("requiredBody")} />
          <CardContent>
            <ChangePasswordForm
              hasPassword
              submitLabel={t("requiredSubmit")}
              // A full reload: the layout asks the API again and now renders the page that was asked for.
              onDone={() => window.location.reload()}
              secondary={
                <Button
                  type="button"
                  variant="ghost"
                  disabled={leaving}
                  onClick={async () => {
                    setLeaving(true);
                    if (!(await signOut(locale, async () => true))) setLeaving(false);
                  }}
                >
                  {t("signOut")}
                </Button>
              }
            />
          </CardContent>
        </Card>
      </AuthStage>
    </>
  );
}
