"use client";

import { useQuery } from "@tanstack/react-query";
import { ArrowLeftIcon, QrCodeIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { FormField } from "@/components/console/form-field";
import { useSubmit } from "@/components/console/use-submit";
import { SelectField } from "@/components/school/fields";
import { RequirePermission } from "@/components/school/require-permission";
import { useSchool } from "@/components/school/school-context";
import { Button } from "@/components/ui/button";
import { Card, CardContent } from "@/components/ui/card";
import { Input } from "@/components/ui/input";
import { Link, useRouter } from "@/i18n/navigation";
import { STAFF_SESSION, hasMethod, parseSessionForm, staffSessionBody, type SessionFormErrors } from "@/lib/attendance/qr";
import { openStaffSession } from "@/lib/attendance/qr-queries";
import { SP } from "@/lib/school/access";
import { fetchCampuses, sk } from "@/lib/school/queries";
import { useMethods, useQrProblemText } from "./hooks";
import { SessionRunner } from "./session-runner";

/**
 * "Show the staff code" (M7e-b): a staff attendance manager opens a rotating code for a campus (or the whole school) for
 * today, and shows it with the same display as a class code. Staff check in with their own School app; their records
 * appear in the Staff tab with the way they were made.
 */
export function StaffCodePage({ sessionId }: { sessionId?: string }) {
  const { school } = useSchool();
  const back = `/s/${encodeURIComponent(school.slug)}/attendance`;
  return (
    <RequirePermission anyOf={[SP.staffAttendanceManage]}>
      {sessionId ? (
        <SessionRunner kind="staff" sessionId={sessionId} title={school.name} links={{ leave: back, roll: back, fresh: `${back}/staff-code` }} />
      ) : (
        <div className="mx-auto flex max-w-2xl flex-col gap-4">
          <BackLink href={back} />
          <OpenForm back={back} />
        </div>
      )}
    </RequirePermission>
  );
}

function BackLink({ href }: { href: string }) {
  const t = useTranslations("school.attendanceQr.staffOpen");
  return (
    <Link href={href} className="inline-flex min-h-11 items-center gap-2 self-start text-sm font-semibold text-primary hover:underline">
      <ArrowLeftIcon className="size-4 rtl:rotate-180" aria-hidden />
      {t("back")}
    </Link>
  );
}

function OpenForm({ back }: { back: string }) {
  const t = useTranslations("school.attendanceQr.staffOpen");
  const tOpen = useTranslations("school.attendanceQr.open");
  const { school } = useSchool();
  const router = useRouter();
  const problemText = useQrProblemText();
  const methods = useMethods();
  const [campusId, setCampusId] = useState("");
  const [duration, setDuration] = useState("");
  const [late, setLate] = useState("");
  const [errors, setErrors] = useState<SessionFormErrors>({});
  const campuses = useQuery({ queryKey: sk.campuses(school.id), queryFn: () => fetchCampuses(school.id), staleTime: 300_000, retry: false });

  const open = useSubmit({
    mutationFn: (body: ReturnType<typeof staffSessionBody>, key) => openStaffSession(school.id, body, key),
    errorFallback: tOpen("failed"),
    toastOnError: false,
    onSuccess: (session) => router.push(`${back}/staff-code?session=${encodeURIComponent(session.id)}`),
  });

  function submit() {
    const form = parseSessionForm("staff", duration, late);
    if (!form.ok) {
      setErrors(form.errors);
      return;
    }
    setErrors({});
    open.mutate(staffSessionBody({ campusId: campusId || null, durationMinutes: form.durationMinutes, lateAfterMinutes: form.lateAfterMinutes }));
  }

  const off = methods.data && (!hasMethod(methods.data.methods, "QR_ROTATING") || !methods.data.staffAttendanceEnabled);
  const staffLate = methods.data?.staffLateAfterMinutes;

  return (
    <Card>
      <CardContent className="flex flex-col gap-5">
        <div className="flex items-start gap-3">
          <span className="grid size-12 shrink-0 place-items-center rounded-2xl bg-primary/10 text-primary">
            <QrCodeIcon className="size-6" aria-hidden />
          </span>
          <div>
            <h1 className="text-xl font-bold">{t("title")}</h1>
            <p className="text-muted-foreground">{t("intro")}</p>
          </div>
        </div>
        {off ? (
          <div role="status" className="flex flex-col gap-2 rounded-xl border border-warning bg-warning/10 p-4" data-testid="staff-method-off">
            <h2 className="font-bold">{t("offTitle")}</h2>
            <p>{t("offBody")}</p>
          </div>
        ) : (
          <form
            noValidate
            className="flex flex-col gap-4"
            onSubmit={(event) => {
              event.preventDefault();
              submit();
            }}
          >
            <div className="grid gap-4 sm:grid-cols-2">
              {campuses.data && campuses.data.items.length > 0 ? (
                <SelectField
                  label={t("campus")}
                  value={campusId}
                  onChange={setCampusId}
                  noneLabel={t("wholeSchool")}
                  options={campuses.data.items.map((c) => ({ value: c.id, label: c.name }))}
                  hint={t("campusHint")}
                />
              ) : null}
              <FormField
                label={tOpen("duration")}
                hint={tOpen("durationHint", { max: STAFF_SESSION.maxMinutes, default: STAFF_SESSION.defaultMinutes })}
                error={errors.duration === "invalid" ? tOpen("invalidNumber") : errors.duration ? t("durationRange", { max: STAFF_SESSION.maxMinutes }) : null}
              >
                {(props) => <Input {...props} inputMode="numeric" autoComplete="off" placeholder={String(STAFF_SESSION.defaultMinutes)} value={duration} onChange={(e) => setDuration(e.target.value)} />}
              </FormField>
              <FormField
                label={t("late")}
                hint={staffLate === undefined ? t("lateHintUnknown") : t("lateHint", { minutes: staffLate })}
                error={errors.late === "invalid" ? tOpen("invalidNumber") : errors.late ? tOpen("lateRange") : null}
              >
                {(props) => <Input {...props} inputMode="numeric" autoComplete="off" value={late} onChange={(e) => setLate(e.target.value)} />}
              </FormField>
            </div>
            {open.isError ? (
              <p role="alert" className="rounded-xl bg-destructive/10 p-3 text-sm font-medium text-destructive" data-testid="open-error">
                {problemText(open.error, tOpen("failed"))}
              </p>
            ) : null}
            <div className="flex flex-wrap items-center gap-3">
              <Button size="lg" type="submit" disabled={open.isPending} data-testid="open-code">
                {tOpen("submit")}
              </Button>
            </div>
          </form>
        )}
      </CardContent>
    </Card>
  );
}
