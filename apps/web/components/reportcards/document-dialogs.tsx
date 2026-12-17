"use client";

import { useMutation, useQueryClient } from "@tanstack/react-query";
import { BanIcon, EyeIcon, FileSignatureIcon, PrinterIcon, RefreshCwIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { toast } from "sonner";
import { FormField } from "@/components/console/form-field";
import { ConfirmDialog } from "@/components/school/confirm-dialog";
import { SelectField } from "@/components/school/fields";
import { FormDialog } from "@/components/school/form-dialog";
import { useSchool } from "@/components/school/school-context";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { errorMessage } from "@/lib/console/errors";
import { saveBlob } from "@/lib/points/queries";
import {
  cancelDocument,
  downloadPreview,
  downloadPrintData,
  issueReportCards,
  REVOCATION_REASONS,
  revokeDocument,
  rk,
  signDocument,
  type DocumentCapabilities,
  type RevocationReason,
  type SchoolDocument,
} from "@/lib/reportcards/queries";
import { parseOffset } from "@/lib/reportcards/view";
import { PrintChoices } from "./parts";
import { TranscriptDialog } from "./transcript-dialog";
import { useKeyTracker, useTemplates } from "./use-reportcards";

export interface DocumentDialog {
  kind: "sign" | "cancel" | "revoke" | "reissue" | "replace" | "printData";
  doc: SchoolDocument;
}

/** The one dialog a registry row has open. */
export function DocumentDialogs({ caps, dialog, onClose }: { caps: DocumentCapabilities; dialog: DocumentDialog; onClose: () => void }) {
  const { doc } = dialog;
  switch (dialog.kind) {
    case "sign":
      return <SignDialog doc={doc} onClose={onClose} />;
    case "cancel":
      return <CancelDialog doc={doc} onClose={onClose} />;
    case "revoke":
      return <RevokeDialog doc={doc} onClose={onClose} />;
    case "reissue":
      return <ReissueDialog caps={caps} doc={doc} onClose={onClose} />;
    case "printData":
      return <PrintDataDialog doc={doc} onClose={onClose} />;
    case "replace":
      return (
        <TranscriptDialog
          caps={caps}
          student={{ id: doc.studentId, name: doc.studentName ?? "" }}
          purpose={doc.purpose}
          replacesDocumentId={doc.id}
          onClose={onClose}
        />
      );
  }
}

/** After a change the registry, the requests and the families' views of this school are read again. */
function useSettle(onClose: () => void) {
  const { school } = useSchool();
  const queryClient = useQueryClient();
  return (message: string) => {
    toast.success(message);
    onClose();
    return queryClient.invalidateQueries({ queryKey: rk.school(school.id) });
  };
}

function useSummary(doc: SchoolDocument) {
  const t = useTranslations("school.reportcards");
  return [doc.studentName, t(`type.${doc.documentType}`), doc.className, doc.periodName, doc.serialNo].filter(Boolean).join(" · ");
}

function SignDialog({ doc, onClose }: { doc: SchoolDocument; onClose: () => void }) {
  const t = useTranslations("school.reportcards");
  const { school } = useSchool();
  const settle = useSettle(onClose);
  const summary = useSummary(doc);
  const sign = useMutation({ gcTime: 0, mutationFn: () => signDocument(school.id, doc.id), onSuccess: () => settle(t("sign.done")) });
  const preview = useMutation({
    gcTime: 0,
    mutationFn: () => downloadPreview(school.id, doc.id),
    onSuccess: (blob) => saveBlob(blob, "document-preview.pdf"),
  });
  const failure = sign.error ?? preview.error;
  return (
    <FormDialog
      icon={FileSignatureIcon}
      title={t("sign.title")}
      description={t("sign.body")}
      submitLabel={t("actions.sign")}
      pending={sign.isPending}
      error={failure ? errorMessage(failure, t("actions.failed")) : null}
      onSubmit={() => sign.mutate()}
      onClose={onClose}
    >
      <p className="text-sm font-semibold break-words">{summary}</p>
      <Button type="button" variant="outline" disabled={preview.isPending} onClick={() => preview.mutate()}>
        <EyeIcon aria-hidden />
        {t("actions.preview")}
      </Button>
    </FormDialog>
  );
}

function CancelDialog({ doc, onClose }: { doc: SchoolDocument; onClose: () => void }) {
  const t = useTranslations("school.reportcards");
  const { school } = useSchool();
  const settle = useSettle(onClose);
  const cancel = useMutation({ gcTime: 0, mutationFn: () => cancelDocument(school.id, doc.id), onSuccess: () => settle(t("cancel.done")) });
  return (
    <ConfirmDialog
      title={t("cancel.title")}
      description={t("cancel.body")}
      confirmLabel={t("actions.cancel")}
      pending={cancel.isPending}
      error={cancel.error ? errorMessage(cancel.error, t("actions.failed")) : null}
      onConfirm={() => cancel.mutate()}
      onClose={onClose}
    />
  );
}

function RevokeDialog({ doc, onClose }: { doc: SchoolDocument; onClose: () => void }) {
  const t = useTranslations("school.reportcards");
  const { school } = useSchool();
  const settle = useSettle(onClose);
  const summary = useSummary(doc);
  const [reason, setReason] = useState("");
  const [missing, setMissing] = useState(false);
  const revoke = useMutation({
    gcTime: 0,
    mutationFn: (code: RevocationReason) => revokeDocument(school.id, doc.id, code),
    onSuccess: () => settle(t("revoke.done")),
  });
  return (
    <FormDialog
      icon={BanIcon}
      title={t("revoke.title")}
      description={t("revoke.body")}
      submitLabel={t("actions.revoke")}
      pending={revoke.isPending}
      error={revoke.error ? errorMessage(revoke.error, t("actions.failed")) : null}
      onSubmit={() => {
        if (!reason) return setMissing(true);
        revoke.mutate(reason as RevocationReason);
      }}
      onClose={onClose}
    >
      <p className="text-sm font-semibold break-words">{summary}</p>
      <SelectField
        label={t("revoke.reason")}
        value={reason}
        onChange={setReason}
        options={REVOCATION_REASONS.map((v) => ({ value: v, label: t(`revoke.reasons.${v}`) }))}
        error={missing && !reason ? t("revoke.reasonRequired") : null}
      />
    </FormDialog>
  );
}

/** A new report card for one student that supersedes the old one: the class run with `replace`. */
function ReissueDialog({ caps, doc, onClose }: { caps: DocumentCapabilities; doc: SchoolDocument; onClose: () => void }) {
  const t = useTranslations("school.reportcards");
  const { school } = useSchool();
  const settle = useSettle(onClose);
  const summary = useSummary(doc);
  const templates = useTemplates(school.id);
  const keys = useKeyTracker();
  const [templateId, setTemplateId] = useState("");
  const [language, setLanguage] = useState(caps.languages.includes(doc.language) ? doc.language : "");
  const [outcome, setOutcome] = useState<string | null>(null);
  const reissue = useMutation({
    gcTime: 0,
    mutationFn: () => {
      const body = {
        academicPeriodId: doc.academicPeriodId!,
        studentIds: [doc.studentId],
        templateId: templateId || undefined,
        language: language || undefined,
        replace: true,
      };
      return issueReportCards(school.id, doc.classId!, body, keys.keyFor(body));
    },
    onSuccess: (result) => {
      keys.done();
      const got = result.items[0]?.outcome;
      if (got === "ISSUED" || got === "AWAITING_SIGNATURE") return settle(t(`issue.outcomes.${got}`));
      // Nothing was made for this student: say why, where the person is looking.
      setOutcome(got ? t(`issue.outcomes.${got}`) : t("actions.failed"));
    },
  });
  return (
    <FormDialog
      icon={RefreshCwIcon}
      title={t("reissue.title")}
      description={caps.secondSignatureRequired ? t("reissue.bodySecond") : t("reissue.body")}
      submitLabel={t("actions.reissue")}
      pending={reissue.isPending}
      error={reissue.error ? errorMessage(reissue.error, t("actions.failed")) : outcome}
      onSubmit={() => {
        setOutcome(null);
        reissue.mutate();
      }}
      onClose={onClose}
    >
      <p className="text-sm font-semibold break-words">{summary}</p>
      <PrintChoices
        type="REPORT_CARD"
        templates={templates.data ?? []}
        languages={caps.languages}
        templateId={templateId}
        language={language}
        onTemplate={setTemplateId}
        onLanguage={setLanguage}
      />
    </FormDialog>
  );
}

/** The values alone, to print on pre-printed stationery; the page can be shifted to fit a printer. */
function PrintDataDialog({ doc, onClose }: { doc: SchoolDocument; onClose: () => void }) {
  const t = useTranslations("school.reportcards");
  const { school } = useSchool();
  const summary = useSummary(doc);
  const [x, setX] = useState("0");
  const [y, setY] = useState("0");
  const offsetX = parseOffset(x);
  const offsetY = parseOffset(y);
  const print = useMutation({
    gcTime: 0,
    mutationFn: (offsets: { x: number; y: number }) => downloadPrintData(school.id, doc.id, offsets.x, offsets.y),
    onSuccess: (blob) => saveBlob(blob, "document-print-data.pdf"),
  });
  return (
    <FormDialog
      icon={PrinterIcon}
      title={t("printData.title")}
      description={t("printData.body")}
      submitLabel={t("printData.download")}
      pending={print.isPending}
      error={print.error ? errorMessage(print.error, t("actions.fileFailed")) : null}
      onSubmit={() => {
        if (offsetX !== null && offsetY !== null) print.mutate({ x: offsetX, y: offsetY });
      }}
      onClose={onClose}
    >
      <p className="text-sm font-semibold break-words">{summary}</p>
      <div className="grid gap-3 sm:grid-cols-2">
        <FormField label={t("printData.offsetX")} error={offsetX === null ? t("printData.invalid") : null}>
          {(props) => <Input {...props} inputMode="decimal" value={x} onChange={(e) => setX(e.target.value)} />}
        </FormField>
        <FormField label={t("printData.offsetY")} error={offsetY === null ? t("printData.invalid") : null}>
          {(props) => <Input {...props} inputMode="decimal" value={y} onChange={(e) => setY(e.target.value)} />}
        </FormField>
      </div>
    </FormDialog>
  );
}
