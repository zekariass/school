"use client";

import { useMutation, useQueryClient } from "@tanstack/react-query";
import { CreditCardIcon, PrinterIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { FormField } from "@/components/console/form-field";
import { ConfirmDialog } from "@/components/school/confirm-dialog";
import { CheckboxField } from "@/components/school/fields";
import { useSchool } from "@/components/school/school-context";
import { Button } from "@/components/ui/button";
import { Card, CardContent } from "@/components/ui/card";
import { Input } from "@/components/ui/input";
import { useRouter } from "@/i18n/navigation";
import { classCredentialAccess } from "@/lib/attendance/access";
import { CARDS_PRINT_SEGMENT, sheetFromClassAnswer, sheetRequest } from "@/lib/attendance/cards";
import { DEFAULT_TTL_DAYS, parseTtlDays } from "@/lib/attendance/qr";
import { issueClassCards } from "@/lib/attendance/qr-queries";
import type { ClassView } from "@/lib/school/queries";
import { useIssuedCards } from "./issued-cards-context";
import { useMethods, useQrProblemText } from "./hooks";
import { LimitsNotice } from "./limits-notice";

/**
 * "Attendance cards" of a class: makes the QR cards of every student without one and opens the print page. The tokens
 * travel from the API's answer into `IssuedCardsProvider` (React state) and nowhere else; the mutation keeps nothing
 * (`gcTime: 0`) and is reset as soon as the sheet is handed over.
 */
export function ClassCards({ cls }: { cls: ClassView }) {
  const t = useTranslations("school.attendanceQr.classCards");
  const { school, permissions } = useSchool();
  const router = useRouter();
  const queryClient = useQueryClient();
  const problemText = useQrProblemText();
  const methods = useMethods();
  const { put } = useIssuedCards();
  const [ttl, setTtl] = useState("");
  const [ttlInvalid, setTtlInvalid] = useState(false);
  const [replace, setReplace] = useState(false);
  const [confirming, setConfirming] = useState(false);
  const [nothingNew, setNothingNew] = useState(false);

  const generate = useMutation({
    gcTime: 0,
    mutationFn: async () => {
      const days = parseTtlDays(ttl);
      if (!days.ok) throw new Error("invalid ttl");
      return issueClassCards(school.id, cls.id, sheetRequest({ ttlDays: days.ttlDays, replaceExisting: replace }));
    },
    onSuccess: (answer) => {
      const sheet = sheetFromClassAnswer(answer, { title: cls.name, backPath: `/s/${encodeURIComponent(school.slug)}/classes/${cls.id}` });
      setConfirming(false);
      void queryClient.invalidateQueries({ queryKey: ["school", school.id, "attendance", "qr", "cards"] });
      if (sheet.entries.length === 0) {
        setNothingNew(true);
        return;
      }
      setNothingNew(false);
      put(sheet);
      generate.reset(); // the tokens now live only in the print page's memory
      router.push(`/s/${encodeURIComponent(school.slug)}/${CARDS_PRINT_SEGMENT}`);
    },
  });

  if (!classCredentialAccess(cls, permissions)) return null;
  const blocked = !cls.studentCount || cls.status !== "ACTIVE";

  function start() {
    if (!parseTtlDays(ttl).ok) {
      setTtlInvalid(true);
      return;
    }
    setTtlInvalid(false);
    setNothingNew(false);
    setConfirming(true);
  }

  return (
    <Card className="shadow-none" data-testid="class-cards">
      <CardContent className="flex flex-col gap-4">
        <div className="flex items-start gap-3">
          <span className="grid size-12 shrink-0 place-items-center rounded-2xl bg-primary/10 text-primary">
            <CreditCardIcon className="size-6" aria-hidden />
          </span>
          <div>
            <h2 className="text-lg font-bold">{t("title")}</h2>
            <p className="text-muted-foreground">{t("intro")}</p>
          </div>
        </div>
        <div className="grid gap-4 sm:grid-cols-2">
          <FormField label={t("ttl")} hint={t("ttlHint", { days: DEFAULT_TTL_DAYS })} error={ttlInvalid ? t("ttlInvalid") : null}>
            {(props) => <Input {...props} inputMode="numeric" autoComplete="off" placeholder={String(DEFAULT_TTL_DAYS)} value={ttl} onChange={(e) => setTtl(e.target.value)} />}
          </FormField>
          <CheckboxField label={t("replaceLabel")} hint={t("replaceHint")} checked={replace} onChange={setReplace} />
        </div>
        {nothingNew ? (
          <p role="status" className="rounded-xl bg-muted p-3 text-sm font-medium" data-testid="cards-nothing-new">
            {t("nothingNew")}
          </p>
        ) : null}
        {generate.isError && !confirming ? (
          <p role="alert" className="rounded-xl bg-destructive/10 p-3 text-sm font-medium text-destructive">
            {problemText(generate.error, t("failed"))}
          </p>
        ) : null}
        <div className="flex flex-wrap items-center gap-3">
          <Button size="lg" disabled={blocked} onClick={start} data-testid="cards-generate">
            <PrinterIcon className="size-4" aria-hidden />
            {t("generate")}
          </Button>
          {!cls.studentCount ? <span className="text-sm text-muted-foreground">{t("noStudents")}</span> : null}
        </div>
        <LimitsNotice context="cards" methods={methods.data?.methods} />
      </CardContent>

      {confirming ? (
        <ConfirmDialog
          title={t("confirmTitle", { class: cls.name })}
          description={replace ? t("confirmReplaceBody") : t("confirmBody")}
          confirmLabel={t("confirm")}
          destructive={replace}
          pending={generate.isPending}
          error={generate.isError ? problemText(generate.error, t("failed")) : null}
          onConfirm={() => generate.mutate()}
          onClose={() => setConfirming(false)}
        />
      ) : null}
    </Card>
  );
}
