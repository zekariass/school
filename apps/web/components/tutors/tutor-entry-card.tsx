"use client";

import { useQuery } from "@tanstack/react-query";
import { GraduationCapIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Link } from "@/i18n/navigation";
import { TUTOR_GC_MS, fetchCapabilities, tk } from "@/lib/tutors/queries";
import { showsTutorEntry, tutorGate } from "@/lib/tutors/view";

/**
 * The way into the tutor area from the account page. It shows only when `GET /tutors/capabilities` says the directory
 * is on for the person's country and the account has a profile or may create one: anything else shows nothing at all
 * (a student's account, a country where the directory is off, a failed call).
 */
export function TutorEntryCard() {
  const t = useTranslations("tutors.entry");
  const capabilities = useQuery({ queryKey: tk.capabilities, queryFn: fetchCapabilities, gcTime: TUTOR_GC_MS, retry: false });
  if (!showsTutorEntry(capabilities.data)) return null;
  const has = tutorGate(capabilities.data) === "profile";
  return (
    <Card data-testid="tutor-entry">
      <CardHeader>
        <CardTitle className="flex items-center gap-2">
          <GraduationCapIcon className="size-5 text-primary" aria-hidden />
          {t("title")}
        </CardTitle>
        <CardDescription>{has ? t("has") : t("create")}</CardDescription>
      </CardHeader>
      <CardContent>
        <Button asChild variant="outline">
          <Link href="/tutor">{t("open")}</Link>
        </Button>
      </CardContent>
    </Card>
  );
}
