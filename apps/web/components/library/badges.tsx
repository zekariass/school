"use client";

import { ArchiveIcon, BanIcon, CheckCircle2Icon, FileEditIcon, HourglassIcon, ScaleIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { Badge } from "@/components/ui/badge";
import { knownOr, KNOWN_LICENSES, KNOWN_STATUSES, KNOWN_TYPES } from "@/lib/library/view";
import type { LibraryStatus } from "@/lib/library/types";
import { cn } from "@/lib/utils";

const STATUS_ICON = {
  DRAFT: FileEditIcon,
  PENDING_REVIEW: HourglassIcon,
  PUBLISHED: CheckCircle2Icon,
  TAKEN_DOWN: BanIcon,
  ARCHIVED: ArchiveIcon,
} as const;

/** The status in words and an icon (never colour alone). A published resource is the normal state and shows as a quiet badge. */
export function StatusBadge({ status, className }: { status: LibraryStatus; className?: string }) {
  const t = useTranslations("school.library.status");
  const key = knownOr(status, KNOWN_STATUSES, "DRAFT");
  const Icon = STATUS_ICON[key];
  const warn = key === "TAKEN_DOWN";
  return (
    <Badge
      variant={key === "PUBLISHED" ? "secondary" : "outline"}
      className={cn(warn && "border-destructive/60 text-destructive", key === "PENDING_REVIEW" && "border-warning/60 bg-warning/15 text-foreground", className)}
      data-testid="library-status"
      data-status={status}
    >
      <Icon aria-hidden />
      {t(key)}
    </Badge>
  );
}

/** The kind of resource ("Revision notes", "Link"); an unknown code from a newer API shows as itself. */
export function useTypeLabel() {
  const t = useTranslations("school.library.types");
  return (code: string) => (KNOWN_TYPES as readonly string[]).includes(code) ? t(knownOr(code, KNOWN_TYPES, "NOTES")) : code;
}

/** The licence in words ("Creative Commons BY-SA"). */
export function useLicenseLabel() {
  const t = useTranslations("school.library.licenses");
  return (code: string) => ((KNOWN_LICENSES as readonly string[]).includes(code) ? t(knownOr(code, KNOWN_LICENSES, "UNKNOWN")) : code);
}

/** The licence as a small badge. */
export function LicenseBadge({ code, className }: { code: string; className?: string }) {
  const label = useLicenseLabel();
  return (
    <Badge variant="outline" className={className} data-testid="library-license">
      <ScaleIcon aria-hidden />
      {label(code)}
    </Badge>
  );
}
