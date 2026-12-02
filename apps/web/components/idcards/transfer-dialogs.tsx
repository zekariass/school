"use client";

import { ArrowRightLeftIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { useDisplayPlace } from "@/components/display-context";
import { FormField } from "@/components/console/form-field";
import { useSubmit } from "@/components/console/use-submit";
import { ConfirmDialog } from "@/components/school/confirm-dialog";
import { FormDialog } from "@/components/school/form-dialog";
import { useSchool } from "@/components/school/school-context";
import { Input } from "@/components/ui/input";
import { localDateIn } from "@/lib/attendance/dates";
import { errorMessage } from "@/lib/console/errors";
import { ik, markTransferred, reinstateStudent } from "@/lib/idcards/queries";
import { markTransferredBody, parseLeftOn } from "@/lib/idcards/transfer";
import { sk } from "@/lib/school/queries";

interface StudentRef {
  id: string;
  displayName: string;
  admissionOn?: string | null;
}

/** What changes with the student's status: the lists and the pages that show it, and the student's cards. */
const invalidateFor = (schoolId: string, studentId: string) => [sk.students(schoolId), sk.studentOne(schoolId, studentId), sk.classes(schoolId), sk.summary(schoolId), ik.studentCards(schoolId, studentId), ik.allLists(schoolId)];

/**
 * "Mark as transferred" (D39): the day the student left (the school's own calendar day, empty is today) and a plain list of
 * what happens. There is no destination, request or record package: the status is all. The API ends the class memberships and
 * revokes the login codes, attendance credential and cards in one step, and tells the guardians with the school's name only.
 */
export function MarkTransferredDialog({ student, onClose }: { student: StudentRef; onClose: () => void }) {
  const t = useTranslations("school.idcards.transfer");
  const { school } = useSchool();
  const zone = useDisplayPlace()?.timeZone ?? school.timezone;
  const [today] = useState(() => localDateIn(zone, new Date()));
  const [leftOn, setLeftOn] = useState("");
  const [problem, setProblem] = useState<"invalid" | "future" | "beforeAdmission" | null>(null);
  const mark = useSubmit({
    mutationFn: async (day: string | undefined) => markTransferred(school.id, student.id, markTransferredBody(day)),
    invalidate: invalidateFor(school.id, student.id),
    successMessage: t("done"),
    errorFallback: t("failed"),
    toastOnError: false,
    onSuccess: onClose,
  });
  return (
    <FormDialog
      title={t("title", { name: student.displayName })}
      description={t("body")}
      icon={ArrowRightLeftIcon}
      submitLabel={t("confirm")}
      pending={mark.isPending}
      error={mark.isError ? errorMessage(mark.error, t("failed")) : null}
      onSubmit={() => {
        const parsed = parseLeftOn(leftOn, today, student.admissionOn);
        setProblem(parsed.ok ? null : parsed.error);
        if (parsed.ok) mark.mutate(parsed.leftOn);
      }}
      onClose={onClose}
    >
      <ul className="list-disc space-y-1 ps-5 text-sm text-muted-foreground" data-testid="transfer-effects">
        <li>{t("effects.classes")}</li>
        <li>{t("effects.codes")}</li>
        <li>{t("effects.cards")}</li>
        <li>{t("effects.guardians")}</li>
        <li>{t("effects.kept")}</li>
      </ul>
      <FormField label={t("leftOn")} hint={t("leftOnHint")} error={problem ? t(`errors.${problem}`) : null}>
        {(props) => <Input {...props} type="date" max={today} min={student.admissionOn ?? undefined} value={leftOn} onChange={(e) => setLeftOn(e.target.value)} />}
      </FormField>
    </FormDialog>
  );
}

/** "Reinstate": undoes the status only; class memberships, codes and cards are added again by hand. */
export function ReinstateDialog({ student, onClose }: { student: StudentRef; onClose: () => void }) {
  const t = useTranslations("school.idcards.reinstate");
  const { school } = useSchool();
  const reinstate = useSubmit({
    mutationFn: async () => reinstateStudent(school.id, student.id),
    invalidate: invalidateFor(school.id, student.id),
    successMessage: t("done"),
    errorFallback: t("failed"),
    toastOnError: false,
    onSuccess: onClose,
  });
  return (
    <ConfirmDialog
      title={t("title", { name: student.displayName })}
      description={t("body")}
      confirmLabel={t("confirm")}
      destructive={false}
      pending={reinstate.isPending}
      error={reinstate.isError ? errorMessage(reinstate.error, t("failed")) : null}
      onConfirm={() => reinstate.mutate()}
      onClose={onClose}
    />
  );
}
