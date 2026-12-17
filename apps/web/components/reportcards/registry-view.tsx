"use client";

import { useInfiniteQuery, useMutation, useQuery } from "@tanstack/react-query";
import { BanIcon, DownloadIcon, EyeIcon, FileBadgeIcon, FileSignatureIcon, PrinterIcon, RefreshCwIcon, XIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { lazy, Suspense, useMemo, useState } from "react";
import { useFormatDate, useFormatInstant } from "@/components/calendar-preference";
import { EmptyNotice, ErrorNotice, LoadingRows, LoadMore } from "@/components/console/states";
import { StudentSelect } from "@/components/fees/student-select";
import { SelectField } from "@/components/school/fields";
import { useSchool } from "@/components/school/school-context";
import { Button } from "@/components/ui/button";
import { Card, CardContent } from "@/components/ui/card";
import { errorMessage } from "@/lib/console/errors";
import { mergePages, nextCursorOf } from "@/lib/feed/pages";
import { saveBlob } from "@/lib/points/queries";
import {
  DOCUMENT_STATUSES,
  DOCUMENT_TYPES,
  DOCUMENTS_GC_MS,
  downloadIssuedPdf,
  downloadPreview,
  fetchRegistry,
  rk,
  type DocumentCapabilities,
  type DocumentStatus,
  type DocumentType,
  type RegistryFilters,
  type SchoolDocument,
} from "@/lib/reportcards/queries";
import { fetchClasses, fetchPeriods, sk } from "@/lib/school/queries";
import type { DocumentDialog } from "./document-dialogs";
import { StatusBadge } from "./parts";

const DocumentDialogs = lazy(() => import("./document-dialogs").then((m) => ({ default: m.DocumentDialogs })));

/** The registry, newest first, as the API pages it: metadata only, never a mark or a rank. */
export function RegistryView({ caps }: { caps: DocumentCapabilities }) {
  const t = useTranslations("school.reportcards");
  const { school } = useSchool();
  // A person who may only sign starts with what waits for them.
  const [status, setStatus] = useState<string>(caps.canSign && !caps.canIssue ? "PENDING_SIGNATURE" : "");
  const [type, setType] = useState("");
  const [classId, setClassId] = useState("");
  const [periodId, setPeriodId] = useState("");
  const [student, setStudent] = useState<{ id: string; name: string } | null>(null);
  const [dialog, setDialog] = useState<DocumentDialog | null>(null);

  const classes = useQuery({
    queryKey: sk.classList(school.id, { documents: true }),
    queryFn: () => fetchClasses(school.id, {}, undefined, 100),
    staleTime: 5 * 60_000,
    gcTime: DOCUMENTS_GC_MS,
    retry: false,
  });
  const cls = classes.data?.items.find((c) => c.id === classId);
  const periods = useQuery({
    queryKey: sk.periods(school.id, cls?.academicYearId ?? "none"),
    queryFn: () => fetchPeriods(school.id, cls!.academicYearId),
    enabled: !!cls,
    staleTime: 5 * 60_000,
    gcTime: DOCUMENTS_GC_MS,
  });

  const filters: RegistryFilters = {
    type: (type || undefined) as DocumentType | undefined,
    status: (status || undefined) as DocumentStatus | undefined,
    classId: classId || undefined,
    academicPeriodId: periodId || undefined,
    studentId: student?.id,
  };
  const query = useInfiniteQuery({
    queryKey: rk.registry(school.id, filters),
    queryFn: ({ pageParam }) => fetchRegistry(school.id, filters, pageParam),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => nextCursorOf(last),
    gcTime: DOCUMENTS_GC_MS,
    retry: false,
    staleTime: 20_000,
  });
  const items = useMemo(() => mergePages<SchoolDocument>(query.data?.pages), [query.data]);

  return (
    <div className="flex flex-col gap-4">
      <div className="grid gap-3 sm:grid-cols-2 lg:grid-cols-4">
        <SelectField label={t("filters.type")} value={type} onChange={setType} noneLabel={t("filters.allTypes")} options={DOCUMENT_TYPES.map((v) => ({ value: v, label: t(`type.${v}`) }))} />
        <SelectField label={t("filters.status")} value={status} onChange={setStatus} noneLabel={t("filters.allStatuses")} options={DOCUMENT_STATUSES.map((v) => ({ value: v, label: t(`status.${v}`) }))} />
        <SelectField
          label={t("filters.class")}
          value={classId}
          onChange={(v) => {
            setClassId(v);
            setPeriodId("");
          }}
          noneLabel={t("filters.allClasses")}
          options={(classes.data?.items ?? []).map((c) => ({ value: c.id, label: `${c.name} · ${c.academicYearName}` }))}
        />
        <SelectField label={t("filters.period")} value={periodId} onChange={setPeriodId} noneLabel={t("filters.allPeriods")} options={(periods.data ?? []).map((p) => ({ value: p.id, label: p.name }))} disabled={!cls} />
      </div>
      <div className="max-w-sm">
        <StudentSelect label={t("filters.student")} value={student} onChange={setStudent} anyStatus />
      </div>

      {query.isPending ? (
        <LoadingRows rows={4} />
      ) : query.isError ? (
        <ErrorNotice message={errorMessage(query.error, t("loadFailed"))} onRetry={() => void query.refetch()} />
      ) : items.length === 0 ? (
        <EmptyNotice icon={FileBadgeIcon}>{t("registry.empty")}</EmptyNotice>
      ) : (
        <>
          <ul className="flex flex-col gap-3">
            {items.map((doc) => (
              <li key={doc.id}>
                <DocumentRow doc={doc} caps={caps} onAction={setDialog} />
              </li>
            ))}
          </ul>
          <LoadMore hasMore={query.hasNextPage} loading={query.isFetchingNextPage} onClick={() => void query.fetchNextPage()} />
        </>
      )}
      {dialog ? (
        <Suspense fallback={null}>
          <DocumentDialogs caps={caps} dialog={dialog} onClose={() => setDialog(null)} />
        </Suspense>
      ) : null}
    </div>
  );
}

export function DocumentRow({ doc, caps, onAction }: { doc: SchoolDocument; caps: DocumentCapabilities; onAction: (dialog: DocumentDialog) => void }) {
  const t = useTranslations("school.reportcards");
  const { school } = useSchool();
  const formatDate = useFormatDate();
  const formatInstant = useFormatInstant();
  // The buttons are the API's `can`; only the note to a preparer who also signs is worked out here.
  const can = doc.can;
  const waitsForAnother = caps.canSign && doc.status === "PENDING_SIGNATURE" && doc.preparedByMe;
  const reissue = can.replace && doc.documentType === "REPORT_CARD";
  const replace = can.replace && doc.documentType === "TRANSCRIPT";
  // Files are fetched on the click only; nothing is kept.
  const preview = useMutation({
    gcTime: 0,
    mutationFn: () => downloadPreview(school.id, doc.id),
    onSuccess: (blob) => saveBlob(blob, "document-preview.pdf"),
  });
  const open = useMutation({ gcTime: 0, mutationFn: (mediaId: string) => downloadIssuedPdf(mediaId) });
  const failure = open.error ?? preview.error;
  const details = [doc.className, doc.periodName, doc.purpose ? t(`purpose.${doc.purpose}`) : null, doc.serialNo].filter(Boolean).join(" · ");
  const name = doc.studentName ?? t("registry.unknownStudent");

  return (
    <Card className="shadow-sm" data-testid={`document-${doc.id}`}>
      <CardContent className="flex flex-col gap-3 px-4 py-4">
        <div className="flex flex-wrap items-start justify-between gap-2">
          <div className="min-w-0">
            <h2 className="font-bold break-words">{name}</h2>
            <p className="text-sm font-medium">
              {t(`type.${doc.documentType}`)}
              {details ? ` · ${details}` : ""}
            </p>
            <p className="text-sm text-muted-foreground">
              {doc.issuedOn ? t("registry.issuedOn", { date: formatDate(doc.issuedOn) }) : t("registry.preparedAt", { date: formatInstant(doc.preparedAt) })}
              {doc.replacesId ? ` · ${t("registry.replaces")}` : ""}
            </p>
          </div>
          <StatusBadge status={doc.status} />
        </div>
        {waitsForAnother ? <p className="text-sm text-muted-foreground">{t("registry.anotherPerson")}</p> : null}
        <div className="flex flex-wrap gap-2">
          {can.sign ? (
            <Button type="button" size="sm" onClick={() => onAction({ kind: "sign", doc })} data-testid="document-sign">
              <FileSignatureIcon aria-hidden />
              {t("actions.sign")}
            </Button>
          ) : null}
          {can.open ? (
            <Button type="button" size="sm" variant="outline" disabled={open.isPending} onClick={() => open.mutate(doc.mediaId!)} aria-label={t("actions.downloadFor", { name })} data-testid="document-download">
              <DownloadIcon aria-hidden />
              {t("actions.download")}
            </Button>
          ) : null}
          {can.preview ? (
            <Button type="button" size="sm" variant="outline" disabled={preview.isPending} onClick={() => preview.mutate()} data-testid="document-preview">
              <EyeIcon aria-hidden />
              {t("actions.preview")}
            </Button>
          ) : null}
          {can.printData ? (
            <Button type="button" size="sm" variant="outline" onClick={() => onAction({ kind: "printData", doc })} data-testid="document-print-data">
              <PrinterIcon aria-hidden />
              {t("actions.printData")}
            </Button>
          ) : null}
          {reissue ? (
            <Button type="button" size="sm" variant="outline" onClick={() => onAction({ kind: "reissue", doc })} data-testid="document-reissue">
              <RefreshCwIcon aria-hidden />
              {t("actions.reissue")}
            </Button>
          ) : null}
          {replace ? (
            <Button type="button" size="sm" variant="outline" onClick={() => onAction({ kind: "replace", doc })} data-testid="document-replace">
              <RefreshCwIcon aria-hidden />
              {t("actions.replace")}
            </Button>
          ) : null}
          {can.cancel ? (
            <Button type="button" size="sm" variant="ghost" onClick={() => onAction({ kind: "cancel", doc })} data-testid="document-cancel">
              <XIcon aria-hidden />
              {t("actions.cancel")}
            </Button>
          ) : null}
          {can.revoke ? (
            <Button type="button" size="sm" variant="ghost" className="text-destructive" onClick={() => onAction({ kind: "revoke", doc })} data-testid="document-revoke">
              <BanIcon aria-hidden />
              {t("actions.revoke")}
            </Button>
          ) : null}
        </div>
        {failure ? (
          <p role="alert" className="text-sm font-medium text-destructive">
            {errorMessage(failure, t("actions.fileFailed"))}
          </p>
        ) : null}
      </CardContent>
    </Card>
  );
}
