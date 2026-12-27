"use client";

import { AwardIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useFormatInstant } from "@/components/calendar-preference";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import { Link } from "@/i18n/navigation";
import { certificatePath } from "@/lib/certificates/paths";
import type { StudentPoints } from "@/lib/points/queries";
import { CategoryIcon } from "./category-icon";

/** The badges a student earned, with a certificate link on each when the API says the caller may print (also used on the staff student page). */
export function BadgesEarned({ badges, certificates }: { badges: StudentPoints["badges"]; certificates: { schoolId: string; studentId: string } | null }) {
  const t = useTranslations("family.points");
  const tCert = useTranslations("school.certificates.entry");
  const formatInstant = useFormatInstant();
  return (
    <Card>
      <CardHeader>
        <CardTitle className="flex items-center gap-2 text-xl">
          <AwardIcon className="size-5 text-brand" aria-hidden />
          {t("badges")}
        </CardTitle>
      </CardHeader>
      <CardContent>
        <ul className="grid gap-3 sm:grid-cols-2" data-testid="badges-earned">
          {badges.map((badge) => (
            <li key={badge.badgeId} className="flex items-center gap-3 rounded-lg border p-3">
              <span aria-hidden className="grid size-11 shrink-0 place-items-center rounded-md bg-muted text-2xl">
                <CategoryIcon icon={badge.icon} fallback="award" className="size-6" />
              </span>
              <div className="min-w-0 flex-1">
                <p className="font-semibold">{badge.name}</p>
                <p className="text-xs text-muted-foreground">{formatInstant(badge.awardedAt)}</p>
              </div>
              {certificates ? (
                <Button asChild variant="outline" size="sm" className="min-h-11 shrink-0" data-testid="badge-certificate">
                  <Link href={certificatePath(certificates.schoolId, certificates.studentId, badge.badgeId)} aria-label={tCert("linkFor", { badge: badge.name })}>
                    <AwardIcon aria-hidden />
                    {tCert("link")}
                  </Link>
                </Button>
              ) : null}
            </li>
          ))}
        </ul>
      </CardContent>
    </Card>
  );
}
