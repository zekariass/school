"use client";

import { useQuery } from "@tanstack/react-query";
import { ArrowLeftIcon, LockIcon, QrCodeIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { ErrorNotice, LoadingRows } from "@/components/console/states";
import { FormField } from "@/components/console/form-field";
import { useSubmit } from "@/components/console/use-submit";
import { SelectField } from "@/components/school/fields";
import { useSchool } from "@/components/school/school-context";
import { Button } from "@/components/ui/button";
import { Card, CardContent } from "@/components/ui/card";
import { Input } from "@/components/ui/input";
import { Link, useRouter } from "@/i18n/navigation";
import { classAttendanceAbilities } from "@/lib/attendance/access";
import { ak, fetchRoll } from "@/lib/attendance/queries";
import { isPeriodSlot } from "@/lib/attendance/periods";
import { CLASS_SESSION, MAX_LATE_AFTER, classSessionBody, hasMethod, parseSessionForm, type SessionFormErrors } from "@/lib/attendance/qr";
import { openClassSession } from "@/lib/attendance/qr-queries";
import { errorMessage } from "@/lib/console/errors";
import { fetchClass, sk, type ClassView } from "@/lib/school/queries";
import { SP } from "@/lib/school/access";
import { useSlotLabel } from "@/components/attendance/date-slot-bar";
import { usePeriodChoices } from "@/components/attendance/period-pickers";
import { useMethods, useQrProblemText } from "./hooks";
import { SessionRunner } from "./session-runner";

/**
 * "Show the class code" (M7e-b): with no session, the form that opens one (roll call, subject, how long, when students
 * count as late); with `sessionId`, the full-screen display. The session id is the only thing in the URL: the codes are
 * useless without the server's key and are never in any URL.
 */
export function ClassCodePage({ classId, sessionId }: { classId: string; sessionId?: string }) {
  const t = useTranslations("school.attendanceQr.open");
  const { school, permissions } = useSchool();
  const cls = useQuery({ queryKey: sk.classOne(school.id, classId), queryFn: () => fetchClass(school.id, classId) });
  const base = `/s/${encodeURIComponent(school.slug)}/classes/${classId}`;

  if (sessionId) {
    return (
      <SessionRunner
        kind="class"
        sessionId={sessionId}
        title={cls.data?.name ?? ""}
        links={{ leave: base, roll: `${base}?tab=attendance`, fresh: `${base}/attendance-code` }}
      />
    );
  }

  if (cls.isPending) return <LoadingRows rows={4} />;
  if (cls.isError) {
    return (
      <div className="mx-auto flex max-w-2xl flex-col gap-4">
        <BackLink href={base} label={t("back")} />
        <ErrorNotice message={errorMessage(cls.error, t("loadFailed"))} onRetry={() => void cls.refetch()} />
      </div>
    );
  }
  const abilities = classAttendanceAbilities(cls.data, permissions);
  return (
    <div className="mx-auto flex max-w-2xl flex-col gap-4">
      <BackLink href={base} label={t("back")} />
      {abilities.canTake ? <OpenForm cls={cls.data} base={base} canManageSettings={permissions.has(SP.settings)} /> : <ErrorNotice message={t("cannotTake")} />}
    </div>
  );
}

function BackLink({ href, label }: { href: string; label: string }) {
  return (
    <Link href={href} className="inline-flex min-h-11 items-center gap-2 self-start text-sm font-semibold text-primary hover:underline">
      <ArrowLeftIcon className="size-4 rtl:rotate-180" aria-hidden />
      {label}
    </Link>
  );
}

function OpenForm({ cls, base, canManageSettings }: { cls: ClassView; base: string; canManageSettings: boolean }) {
  const t = useTranslations("school.attendanceQr.open");
  const { school } = useSchool();
  const router = useRouter();
  const slotLabel = useSlotLabel();
  const problemText = useQrProblemText();
  const methods = useMethods();
  const choices = usePeriodChoices(cls);
  const [slot, setSlot] = useState<string | null>(null);
  const [subjectId, setSubjectId] = useState<string | null>(null);
  const [duration, setDuration] = useState("");
  const [late, setLate] = useState("");
  const [errors, setErrors] = useState<SessionFormErrors>({});

  // The roll of the chosen call (the same one the manual roll shows, so it is cached): its slots, its subject and its lock.
  const roll = useQuery({
    queryKey: ak.roll(school.id, cls.id, null, slot, null),
    queryFn: () => fetchRoll(school.id, cls.id, null, slot, null),
    retry: false,
    refetchOnWindowFocus: false,
  });
  const chosenSlot = slot ?? roll.data?.slot ?? "";
  const slots = roll.data?.slots ?? [];
  const rollHasSubjectChoice = !!roll.data && !roll.data.sessionId && isPeriodSlot(chosenSlot) && choices.subjects.length > 0;

  const open = useSubmit({
    mutationFn: (body: ReturnType<typeof classSessionBody>, key) => openClassSession(school.id, cls.id, body, key),
    errorFallback: t("failed"),
    toastOnError: false,
    onSuccess: (session) => router.push(`${base}/attendance-code?session=${encodeURIComponent(session.id)}`),
  });

  function submit() {
    const form = parseSessionForm("class", duration, late);
    if (!form.ok) {
      setErrors(form.errors);
      return;
    }
    setErrors({});
    open.mutate(
      classSessionBody({ slot: chosenSlot || "DAY", subjectId: rollHasSubjectChoice ? subjectId : null, durationMinutes: form.durationMinutes, lateAfterMinutes: form.lateAfterMinutes }),
    );
  }

  const off = methods.data && !hasMethod(methods.data.methods, "QR_ROTATING");
  const rollPath = `${base}?tab=attendance`;

  return (
    <Card>
      <CardContent className="flex flex-col gap-5">
        <div className="flex items-start gap-3">
          <span className="grid size-12 shrink-0 place-items-center rounded-2xl bg-primary/10 text-primary">
            <QrCodeIcon className="size-6" aria-hidden />
          </span>
          <div>
            <h1 className="text-xl font-bold">{t("title")}</h1>
            <p className="text-muted-foreground">
              {cls.name}. {t("intro")}
            </p>
          </div>
        </div>

        {off ? (
          <div role="status" className="flex flex-col gap-3 rounded-xl border border-warning bg-warning/10 p-4" data-testid="method-off">
            <h2 className="font-bold">{t("methodOffTitle")}</h2>
            <p>{t("methodOffBody")}</p>
            <div className="flex flex-wrap gap-2">
              <Button asChild>
                <Link href={rollPath}>{t("manualRoll")}</Link>
              </Button>
              {canManageSettings ? (
                <Button variant="outline" asChild>
                  <Link href={`/s/${encodeURIComponent(school.slug)}/settings`}>{t("methodOffSettings")}</Link>
                </Button>
              ) : null}
            </div>
          </div>
        ) : (
          <>
            {roll.data?.locked ? (
              <p role="status" className="flex items-start gap-2 rounded-xl border border-warning bg-warning/10 p-3 text-sm" data-testid="roll-locked">
                <LockIcon className="mt-0.5 size-4 shrink-0" aria-hidden />
                <span>
                  <span className="block font-semibold">{t("lockedTitle")}</span>
                  {t("lockedBody")}
                </span>
              </p>
            ) : null}
            <form
              noValidate
              className="flex flex-col gap-4"
              onSubmit={(event) => {
                event.preventDefault();
                submit();
              }}
            >
              <div className="grid gap-4 sm:grid-cols-2">
                {slots.length > 1 ? (
                  <SelectField
                    label={t("slot")}
                    value={chosenSlot}
                    onChange={(next) => {
                      setSlot(next);
                      setSubjectId(null);
                    }}
                    options={slots.map((s) => ({ value: s, label: slotLabel(s) }))}
                  />
                ) : null}
                {rollHasSubjectChoice ? (
                  <SelectField
                    label={t("subject")}
                    value={subjectId ?? ""}
                    onChange={(v) => setSubjectId(v || null)}
                    noneLabel={t("noSubject")}
                    options={choices.subjects.map((s) => ({ value: s.id, label: s.name }))}
                    hint={t("subjectHint")}
                  />
                ) : null}
                <FormField
                  label={t("duration")}
                  hint={t("durationHint", { max: CLASS_SESSION.maxMinutes, default: CLASS_SESSION.defaultMinutes })}
                  error={errors.duration === "invalid" ? t("invalidNumber") : errors.duration ? t("durationRange", { max: CLASS_SESSION.maxMinutes }) : null}
                >
                  {(props) => <Input {...props} inputMode="numeric" autoComplete="off" placeholder={String(CLASS_SESSION.defaultMinutes)} value={duration} onChange={(e) => setDuration(e.target.value)} />}
                </FormField>
                <FormField label={t("late")} hint={t("lateHint")} error={errors.late === "invalid" ? t("invalidNumber") : errors.late ? t("lateRange") : null}>
                  {(props) => <Input {...props} inputMode="numeric" autoComplete="off" placeholder={`0-${MAX_LATE_AFTER}`} value={late} onChange={(e) => setLate(e.target.value)} />}
                </FormField>
              </div>
              <p className="text-sm text-muted-foreground">{t("replacesNote")}</p>
              {open.isError ? (
                <p role="alert" className="rounded-xl bg-destructive/10 p-3 text-sm font-medium text-destructive" data-testid="open-error">
                  {problemText(open.error, t("failed"))}
                </p>
              ) : null}
              <div className="flex flex-wrap items-center gap-3">
                <Button size="lg" type="submit" disabled={open.isPending || !roll.data} data-testid="open-code">
                  {t("submit")}
                </Button>
                <Button size="lg" variant="outline" asChild>
                  <Link href={rollPath}>{t("manualRoll")}</Link>
                </Button>
              </div>
            </form>
          </>
        )}
      </CardContent>
    </Card>
  );
}
