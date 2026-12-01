"use client";

import { QrCodeIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useSchool } from "@/components/school/school-context";
import { Button } from "@/components/ui/button";
import { Link } from "@/i18n/navigation";
import { canOpenStaffCode } from "@/lib/attendance/access";
import { hasMethod } from "@/lib/attendance/qr";
import type { ClassView } from "@/lib/school/queries";
import { useMethods } from "./hooks";

/**
 * "Show the class code", next to the manual roll (which stays the fallback). Shown only once the school's methods are
 * known and rotating codes are on, to people who may take the roll; the code page explains everything else.
 */
export function ShowClassCodeButton({ cls, canOpen }: { cls: Pick<ClassView, "id" | "status">; canOpen: boolean }) {
  const t = useTranslations("school.attendanceQr.open");
  const { school } = useSchool();
  const methods = useMethods();
  if (!canOpen || cls.status !== "ACTIVE" || !hasMethod(methods.data?.methods, "QR_ROTATING")) return null;
  return (
    <Button variant="outline" size="sm" className="min-h-11" asChild data-testid="show-class-code">
      <Link href={`/s/${encodeURIComponent(school.slug)}/classes/${cls.id}/attendance-code`}>
        <QrCodeIcon className="size-4" aria-hidden />
        {t("title")}
      </Link>
    </Button>
  );
}

/** "Show the staff code" for staff attendance managers, when staff attendance and rotating codes are both on. */
export function ShowStaffCodeButton() {
  const t = useTranslations("school.attendanceQr.staffOpen");
  const { school, permissions } = useSchool();
  const methods = useMethods();
  if (!canOpenStaffCode(permissions) || !methods.data?.staffAttendanceEnabled || !hasMethod(methods.data.methods, "QR_ROTATING")) return null;
  return (
    <Button variant="outline" size="sm" className="min-h-11" asChild data-testid="show-staff-code">
      <Link href={`/s/${encodeURIComponent(school.slug)}/attendance/staff-code`}>
        <QrCodeIcon className="size-4" aria-hidden />
        {t("button")}
      </Link>
    </Button>
  );
}
