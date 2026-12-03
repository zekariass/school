"use client";

import { SearchIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Link } from "@/i18n/navigation";
import { showsDirectoryEntry } from "@/lib/tutor-directory/view";
import { useDirectoryCapabilities } from "./gate";

/**
 * The way into the directory from the account page. It shows only when `GET /tutor-directory/capabilities` says the
 * directory is on and this person may use it: anything else (a student's account included) shows nothing at all.
 */
export function DirectoryEntryCard() {
  const t = useTranslations("tutorDirectory.entry");
  const capabilities = useDirectoryCapabilities();
  if (!showsDirectoryEntry(capabilities.data)) return null;
  return (
    <Card data-testid="directory-entry">
      <CardHeader>
        <CardTitle className="flex items-center gap-2">
          <SearchIcon className="size-5 text-primary" aria-hidden />
          {t("title")}
        </CardTitle>
        <CardDescription>{t("hint")}</CardDescription>
      </CardHeader>
      <CardContent>
        <Button asChild variant="outline">
          <Link href="/tutor-directory">{t("open")}</Link>
        </Button>
      </CardContent>
    </Card>
  );
}
