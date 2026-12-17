"use client";

import { GaugeIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { Link } from "@/i18n/navigation";
import { familyProgressPath } from "@/lib/curriculum/paths";
import { useChildProgressAvailable } from "./use-progress-available";

/**
 * The link from a child's page to the child's learning progress, shown only once the API said that one of the child's schools
 * shows it (`progress-availability`), so a school without the curriculum offers nothing.
 */
export function ChildProgressLink({ schoolIds, studentId, name }: { schoolIds: readonly string[]; studentId: string; name: string }) {
  const t = useTranslations("family");
  const available = useChildProgressAvailable(schoolIds, studentId);
  if (!available) return null;
  return (
    <Link
      href={familyProgressPath(studentId)}
      className="inline-flex min-h-11 items-center gap-2 self-start rounded-xl border px-4 text-sm font-semibold hover:bg-accent"
      data-testid="child-progress-link"
    >
      <GaugeIcon className="size-4" aria-hidden />
      {t("progressLink", { name })}
    </Link>
  );
}
