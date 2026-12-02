"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { PrinterIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { ErrorNotice } from "@/components/console/states";
import { ConfirmDialog } from "@/components/school/confirm-dialog";
import { CheckboxField, SelectField } from "@/components/school/fields";
import { useSchool } from "@/components/school/school-context";
import { Button } from "@/components/ui/button";
import { useRouter } from "@/i18n/navigation";
import { errorMessage } from "@/lib/console/errors";
import { EMPTY_BATCH, SHEET_MAX, batchRequest, idCardsPath, idCardsPrintPath, sheetFromBatch, type BatchForm } from "@/lib/idcards/cards";
import { ik, IDCARDS_GC_MS, issueBatch } from "@/lib/idcards/queries";
import { fetchClasses, sk } from "@/lib/school/queries";
import { useIssuedIdCards } from "./issued-id-cards-context";
import { useTemplates } from "./use-idcards";

/**
 * The batch print: the cards of one class (at most 500 students). Every ACTIVE student without a live card gets one; with
 * "replace" the others get a new card and the old ends as REPLACED. The tokens of the answer travel straight into
 * `IssuedIdCardsProvider` (React state) and nowhere else; the mutation keeps nothing (`gcTime: 0`) and is reset at once.
 */
export function BatchPanel() {
  const t = useTranslations("school.idcards.batch");
  const { school } = useSchool();
  const router = useRouter();
  const queryClient = useQueryClient();
  const { put } = useIssuedIdCards();
  const [form, setForm] = useState<BatchForm>(EMPTY_BATCH);
  const [confirming, setConfirming] = useState(false);
  const [nothingNew, setNothingNew] = useState(false);
  const classes = useQuery({
    queryKey: sk.classList(school.id, { status: "ACTIVE", purpose: "idcards" }),
    queryFn: () => fetchClasses(school.id, { status: "ACTIVE" }, undefined, 100),
    gcTime: IDCARDS_GC_MS,
    retry: false,
  });
  const templates = useTemplates();
  const studentTemplates = (templates.data ?? []).filter((tpl) => tpl.active && tpl.subjectType === "STUDENT");
  const chosenClass = classes.data?.items.find((c) => c.id === form.classId);

  const generate = useMutation({
    gcTime: 0,
    mutationFn: async () => {
      const body = batchRequest(form);
      if (!body) throw new Error("no class");
      return issueBatch(school.id, body);
    },
    onSuccess: (answer) => {
      const sheet = sheetFromBatch(answer, { title: chosenClass?.name ?? "", backPath: idCardsPath(school.slug) });
      setConfirming(false);
      void queryClient.invalidateQueries({ queryKey: ik.allLists(school.id) });
      if (sheet.entries.length === 0) {
        setNothingNew(true);
        generate.reset();
        return;
      }
      setNothingNew(false);
      put(sheet);
      generate.reset(); // the tokens now live only in the print page's memory
      router.push(idCardsPrintPath(school.slug));
    },
  });

  const noTemplate = templates.isSuccess && studentTemplates.length === 0;

  return (
    <section className="flex flex-col gap-4" aria-labelledby="idcards-batch-title" data-testid="idcards-batch">
      <div>
        <h2 id="idcards-batch-title" className="text-lg font-bold">
          {t("title")}
        </h2>
        <p className="text-muted-foreground">{t("intro", { max: SHEET_MAX })}</p>
      </div>
      {classes.isError ? <ErrorNotice message={errorMessage(classes.error, t("classesFailed"))} onRetry={() => void classes.refetch()} /> : null}
      {noTemplate ? (
        <p role="status" className="rounded-xl bg-muted p-3 text-sm font-medium" data-testid="idcards-batch-no-template">
          {t("noTemplate")}
        </p>
      ) : null}
      <div className="grid gap-4 sm:grid-cols-2">
        <SelectField
          label={t("class")}
          value={form.classId}
          onChange={(v) => setForm({ ...form, classId: v })}
          placeholder={t("classPlaceholder")}
          options={(classes.data?.items ?? []).map((c) => ({ value: c.id, label: c.name }))}
        />
        {studentTemplates.length > 1 ? (
          <SelectField
            label={t("template")}
            hint={t("templateHint")}
            value={form.templateId}
            onChange={(v) => setForm({ ...form, templateId: v })}
            noneLabel={t("newestTemplate")}
            options={studentTemplates.map((tpl) => ({ value: tpl.id, label: tpl.name }))}
          />
        ) : null}
      </div>
      <CheckboxField label={t("replaceLabel")} hint={t("replaceHint")} checked={form.replaceExisting} onChange={(v) => setForm({ ...form, replaceExisting: v })} />
      {nothingNew ? (
        <p role="status" className="rounded-xl bg-muted p-3 text-sm font-medium" data-testid="idcards-batch-nothing-new">
          {t("nothingNew")}
        </p>
      ) : null}
      {generate.isError && !confirming ? (
        <p role="alert" className="rounded-xl bg-destructive/10 p-3 text-sm font-medium text-destructive">
          {errorMessage(generate.error, t("failed"))}
        </p>
      ) : null}
      <div>
        <Button size="lg" disabled={!form.classId || noTemplate} onClick={() => setConfirming(true)} data-testid="idcards-batch-generate">
          <PrinterIcon className="size-4" aria-hidden />
          {t("generate")}
        </Button>
      </div>
      {confirming ? (
        <ConfirmDialog
          title={t("confirmTitle", { class: chosenClass?.name ?? "" })}
          description={form.replaceExisting ? t("confirmReplaceBody") : t("confirmBody")}
          confirmLabel={t("confirm")}
          destructive={form.replaceExisting}
          pending={generate.isPending}
          error={generate.isError ? errorMessage(generate.error, t("failed")) : null}
          onConfirm={() => generate.mutate()}
          onClose={() => setConfirming(false)}
        />
      ) : null}
    </section>
  );
}
