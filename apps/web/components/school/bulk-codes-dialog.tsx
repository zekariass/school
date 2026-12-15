"use client";

import { useMutation, useQuery } from "@tanstack/react-query";
import { QrCodeIcon, TriangleAlertIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { FormField } from "@/components/console/form-field";
import { LoadingRows } from "@/components/console/states";
import { Input } from "@/components/ui/input";
import { useRouter } from "@/i18n/navigation";
import { unwrap } from "@/lib/api-error";
import { getBrowserApi } from "@/lib/api-client";
import { errorMessage } from "@/lib/console/errors";
import { BULK_MAX_CLASSES, sheetsFromBulk, type CodeKind } from "@/lib/school/codes";
import { sk } from "@/lib/school/queries";
import { CheckboxField, SelectField } from "./fields";
import { FormDialog } from "./form-dialog";
import { useIssuedCodes } from "./issued-codes-context";
import { useSchool } from "./school-context";
import { useSchoolSetting } from "./use-setting";

const KINDS: readonly CodeKind[] = ["BOTH", "QR", "TEXT"];

/**
 * Issue new sign-in codes for several homeroom classes of a year at once (`POST .../login-codes/bulk`) and open the printable
 * sheets. Issuing replaces each student's earlier code. Like the per-class issue it is deliberately NOT idempotent (no
 * `Idempotency-Key`: a replay store would keep the plaintext), the answer is kept in memory only (`gcTime: 0`, then the
 * workspace's `IssuedCodesProvider`), and nothing of it goes into a URL, storage or the query cache.
 */
export function BulkCodesDialog({ yearId, onClose }: { yearId: string; onClose: () => void }) {
  const t = useTranslations("school.codes.bulk");
  const tKind = useTranslations("school.codes.kind");
  const tc = useTranslations("school.codes");
  const { school } = useSchool();
  const router = useRouter();
  const { putMany } = useIssuedCodes();
  const defaultTtl = useSchoolSetting<number>("students.login_code.ttl_days");
  const [chosen, setChosen] = useState<string[] | null>(null);
  const [kind, setKind] = useState<CodeKind>("BOTH");
  const [ttl, setTtl] = useState("");
  const [ttlError, setTtlError] = useState(false);

  const classes = useQuery({
    queryKey: [...sk.classes(school.id), "homeroom-of-year", yearId],
    queryFn: async () =>
      unwrap(
        await getBrowserApi().GET("/api/v1/schools/{schoolId}/classes", {
          params: {
            path: { schoolId: school.id },
            query: { academicYearId: yearId, status: "ACTIVE", classType: "HOMEROOM", limit: 100 },
          },
        }),
      ).items,
  });
  const withStudents = (classes.data ?? []).filter((c) => c.studentCount > 0);
  // Until the administrator changes it, every class with students is chosen (up to the API's cap).
  const selected = chosen ?? withStudents.slice(0, BULK_MAX_CLASSES).map((c) => c.id);

  const issue = useMutation({
    gcTime: 0,
    mutationFn: async (vars: { classIds: string[]; kind: CodeKind; ttlDays?: number }) =>
      unwrap(
        await getBrowserApi().POST("/api/v1/schools/{schoolId}/login-codes/bulk", {
          params: { path: { schoolId: school.id } },
          body: { classIds: vars.classIds, type: vars.kind, ...(vars.ttlDays ? { ttlDays: vars.ttlDays } : {}) },
          cache: "no-store",
        }),
      ),
  });

  function toggle(classId: string) {
    setChosen(selected.includes(classId) ? selected.filter((id) => id !== classId) : [...selected, classId]);
  }

  function submit() {
    const parsed = ttl.trim() === "" ? undefined : Number(ttl);
    if (parsed !== undefined && !(Number.isInteger(parsed) && parsed >= 1 && parsed <= 730)) {
      setTtlError(true);
      return;
    }
    setTtlError(false);
    const classIds = withStudents.map((c) => c.id).filter((id) => selected.includes(id));
    if (classIds.length === 0 || classIds.length > BULK_MAX_CLASSES) return;
    issue.mutate(
      { classIds, kind, ...(parsed ? { ttlDays: parsed } : {}) },
      {
        onSuccess: (answer) => {
          putMany(sheetsFromBulk(answer, classIds, kind, Date.now()));
          issue.reset(); // the codes now live only in the print page's memory
          onClose();
          router.push(`/s/${encodeURIComponent(school.slug)}/classes/login-codes/print`);
        },
      },
    );
  }

  const tooMany = selected.length > BULK_MAX_CLASSES;
  return (
    <FormDialog
      open
      icon={QrCodeIcon}
      title={t("title")}
      description={t("intro")}
      submitLabel={t("submit", { count: selected.length })}
      pending={issue.isPending}
      error={issue.isError ? errorMessage(issue.error, t("failed")) : null}
      onSubmit={submit}
      onClose={onClose}
    >
      <p className="flex items-start gap-2 rounded-xl bg-warning/15 p-3 text-sm font-medium" role="note">
        <TriangleAlertIcon className="mt-0.5 size-4 shrink-0" aria-hidden />
        {t("warning")}
      </p>
      {classes.isPending ? (
        <LoadingRows rows={2} />
      ) : classes.isError ? (
        <p role="alert" className="text-sm text-destructive">
          {errorMessage(classes.error, t("loadFailed"))}
        </p>
      ) : withStudents.length === 0 ? (
        <p role="status" className="text-sm text-muted-foreground">
          {t("none")}
        </p>
      ) : (
        <fieldset className="flex flex-col gap-1">
          <legend className="mb-1 text-sm font-semibold">{t("classes")}</legend>
          <div className="grid gap-x-4 sm:grid-cols-2">
            {withStudents.map((c) => (
              <CheckboxField
                key={c.id}
                label={t("classLabel", { name: c.name, count: c.studentCount })}
                checked={selected.includes(c.id)}
                onChange={() => toggle(c.id)}
              />
            ))}
          </div>
          {tooMany ? (
            <p role="alert" className="text-sm text-destructive">
              {t("tooMany", { max: BULK_MAX_CLASSES })}
            </p>
          ) : null}
        </fieldset>
      )}
      <div className="grid gap-4 sm:grid-cols-2">
        <SelectField
          label={tc("kindLabel")}
          value={kind}
          onChange={(v) => setKind(v as CodeKind)}
          options={KINDS.map((k) => ({ value: k, label: tKind(k) }))}
        />
        <FormField
          label={tc("ttlLabel")}
          hint={defaultTtl.value ? tc("ttlHint", { days: defaultTtl.value }) : tc("ttlHintUnknown")}
          error={ttlError ? tc("ttlInvalid") : null}
        >
          {(props) => (
            <Input
              {...props}
              inputMode="numeric"
              placeholder={defaultTtl.value ? String(defaultTtl.value) : ""}
              value={ttl}
              onChange={(e) => setTtl(e.target.value)}
            />
          )}
        </FormField>
      </div>
    </FormDialog>
  );
}
