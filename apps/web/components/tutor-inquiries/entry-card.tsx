"use client";

import { MessagesSquareIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Link } from "@/i18n/navigation";
import { showsInquiryEntry } from "@/lib/tutor-inquiries/view";
import { useInquiryCapabilities } from "./use-inquiries";

/** "My inquiries" on the account page: drawn only when `GET /tutor-inquiries/capabilities` says this person has a side in it. */
export function InquiriesEntryCard() {
  const t = useTranslations("tutorInquiries.entry");
  const capabilities = useInquiryCapabilities();
  if (!showsInquiryEntry(capabilities.data)) return null;
  return (
    <Card data-testid="inquiries-entry">
      <CardHeader>
        <CardTitle className="flex items-center gap-2">
          <MessagesSquareIcon className="size-5 text-primary" aria-hidden />
          {t("title")}
        </CardTitle>
        <CardDescription>{t("hint")}</CardDescription>
      </CardHeader>
      <CardContent>
        <Button asChild variant="outline">
          <Link href="/tutor-inquiries">{t("open")}</Link>
        </Button>
      </CardContent>
    </Card>
  );
}

/** The same way in as a button, for the directory and the tutor's own area. Nothing at all unless the API says so. */
export function InquiriesLink() {
  const t = useTranslations("tutorInquiries.entry");
  const capabilities = useInquiryCapabilities();
  if (!showsInquiryEntry(capabilities.data)) return null;
  return (
    <Button asChild variant="outline" data-testid="inquiries-link">
      <Link href="/tutor-inquiries">
        <MessagesSquareIcon aria-hidden />
        {t("open")}
      </Link>
    </Button>
  );
}
