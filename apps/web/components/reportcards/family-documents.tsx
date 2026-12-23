"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { DownloadIcon, FileBadgeIcon, Loader2Icon, PlusIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { toast } from "sonner";
import { useFormatDate, useFormatInstant } from "@/components/calendar-preference";
import { EmptyNotice, ErrorNotice, LoadingRows } from "@/components/console/states";
import { SelectField } from "@/components/school/fields";
import { FormDialog } from "@/components/school/form-dialog";
import { Button } from "@/components/ui/button";
import { Card, CardContent } from "@/components/ui/card";
import { errorMessage } from "@/lib/console/errors";
import { childShortName } from "@/lib/family/names";
import { familyKeys, fetchMyChildren } from "@/lib/family/queries";
import {
  DOCUMENTS_GC_MS,
  downloadIssuedPdf,
  fetchMyDocuments,
  fetchMyRequests,
  PURPOSES,
  requestTranscript,
  rk,
  type MyDocument,
  type TranscriptPurpose,
} from "@/lib/reportcards/queries";
import { familyFailure } from "@/lib/reportcards/view";
import { cn } from "@/lib/utils";
import { useKeyTracker } from "./use-reportcards";
import { ChipCheck } from "@/components/ui/chip";

export interface DocumentSchool {
  schoolId: string;
  schoolName: string;
}

const base = { gcTime: DOCUMENTS_GC_MS, retry: false, staleTime: 20_000 } as const;

function Heading() {
  const t = useTranslations("family.reportcards");
  return (
    <header className="flex flex-col gap-1">
      <h1 className="text-title1">{t("title")}</h1>
      <p className="text-muted-foreground">{t("subtitle")}</p>
    </header>
  );
}

/** A student's own documents in each of their schools. */
export function StudentDocuments({ schools }: { schools: readonly DocumentSchool[] }) {
  const t = useTranslations("family.reportcards");
  return (
    <div className="flex flex-col gap-6" data-testid="student-documents">
      <Heading />
      {schools.length === 0 ? <EmptyNotice icon={FileBadgeIcon}>{t("notStudent")}</EmptyNotice> : null}
      {schools.map((school) => (
        <SchoolDocuments key={school.schoolId} schoolId={school.schoolId} schoolName={school.schoolName} studentId={undefined} />
      ))}
    </div>
  );
}

/**
 * A guardian's view: the issued documents of one child at a time, in each of the child's schools (a school the child left still
 * serves its documents). The API decides what a link may see.
 */
export function FamilyDocuments() {
  const t = useTranslations("family.reportcards");
  const children = useQuery({ queryKey: familyKeys.children, queryFn: fetchMyChildren });
  const [picked, setPicked] = useState<string | null>(null);

  if (children.isPending) return <LoadingRows rows={3} />;
  if (children.isError) return <ErrorNotice message={errorMessage(children.error, t("loadFailed"))} onRetry={() => void children.refetch()} />;
  const kids = children.data.children.filter((c) => c.permissions.canViewAcademics);
  const child = kids.find((k) => k.studentId === picked) ?? kids[0];

  return (
    <div className="flex flex-col gap-6" data-testid="family-documents">
      <Heading />
      {!child ? <EmptyNotice icon={FileBadgeIcon}>{t("noChildren")}</EmptyNotice> : null}
      {kids.length > 1 ? (
        <div role="group" aria-label={t("pickChild")} className="flex flex-wrap gap-2">
          {kids.map((kid) => (
            <button
              key={kid.studentId}
              type="button"
              aria-pressed={child?.studentId === kid.studentId}
              onClick={() => setPicked(kid.studentId)}
              className={cn("inline-flex min-h-11 items-center justify-center gap-2 rounded-md border-[1.5px] px-4 text-sm font-medium", child?.studentId === kid.studentId ? "border-2 border-primary bg-primary-soft text-brand" : "border-input bg-raised hover:bg-pressed")}
            >
              <ChipCheck selected={child?.studentId === kid.studentId} />
              {childShortName(kid, kids)}
            </button>
          ))}
        </div>
      ) : null}
      {child && child.schools.length === 0 ? <EmptyNotice icon={FileBadgeIcon}>{t("noSchools")}</EmptyNotice> : null}
      {child?.schools.map((school) => (
        <SchoolDocuments key={`${child.studentId}-${school.schoolId}`} schoolId={school.schoolId} schoolName={school.schoolName} studentId={child.studentId} />
      ))}
    </div>
  );
}

/** The issued documents and transcript requests of one student in one school, exactly as the API lists them. */
export function SchoolDocuments({ schoolId, schoolName, studentId }: { schoolId: string; schoolName: string; studentId: string | undefined }) {
  const t = useTranslations("family.reportcards");
  const documents = useQuery({ queryKey: rk.mine(schoolId, studentId ?? "self"), queryFn: () => fetchMyDocuments(schoolId, studentId), ...base });
  const failure = documents.isError ? familyFailure(documents.error) : null;

  return (
    <section className="flex flex-col gap-3" data-testid={`documents-${schoolId}`}>
      <h2 className="text-heading">{schoolName}</h2>
      {documents.isPending ? (
        <LoadingRows rows={2} />
      ) : failure === "off" ? (
        <EmptyNotice icon={FileBadgeIcon}>{t("off")}</EmptyNotice>
      ) : failure === "gone" ? (
        <EmptyNotice icon={FileBadgeIcon}>{t("gone")}</EmptyNotice>
      ) : documents.isError ? (
        <ErrorNotice message={errorMessage(documents.error, t("loadFailed"))} onRetry={() => void documents.refetch()} />
      ) : (
        <>
          {documents.data.length === 0 ? (
            <EmptyNotice icon={FileBadgeIcon}>{t("empty")}</EmptyNotice>
          ) : (
            <ul className="flex flex-col gap-3">
              {documents.data.map((doc) => (
                <li key={doc.id}>
                  <MyDocumentRow doc={doc} />
                </li>
              ))}
            </ul>
          )}
          <Requests schoolId={schoolId} studentId={studentId} />
        </>
      )}
    </section>
  );
}

function MyDocumentRow({ doc }: { doc: MyDocument }) {
  const t = useTranslations("family.reportcards");
  const formatDate = useFormatDate();
  // The signed link is asked for on the click and followed at once.
  const download = useMutation({ gcTime: 0, mutationFn: () => downloadIssuedPdf(doc.mediaId) });
  const title = [t(`type.${doc.documentType}`), doc.periodName, doc.className, doc.purpose ? t(`purpose.${doc.purpose}`) : null].filter(Boolean).join(" · ");
  return (
    <Card>
      <CardContent className="flex flex-wrap items-center justify-between gap-3 px-4 py-4">
        <div className="min-w-0">
          <h3 className="font-bold break-words">{title}</h3>
          <p className="text-sm text-muted-foreground">
            {t("issuedOn", { date: formatDate(doc.issuedOn) })}
            {doc.serialNo ? ` · ${doc.serialNo}` : ""}
          </p>
        </div>
        <Button type="button" variant="outline" disabled={download.isPending} onClick={() => download.mutate()} aria-label={t("downloadFor", { title })}>
          {download.isPending ? <Loader2Icon className="size-4 animate-spin" aria-hidden /> : <DownloadIcon aria-hidden />}
          {t("download")}
        </Button>
        {download.error ? (
          <p role="alert" className="w-full text-sm font-medium text-destructive">
            {errorMessage(download.error, t("downloadFailed"))}
          </p>
        ) : null}
      </CardContent>
    </Card>
  );
}

function Requests({ schoolId, studentId }: { schoolId: string; studentId: string | undefined }) {
  const t = useTranslations("family.reportcards.requests");
  const format = useFormatInstant();
  const [asking, setAsking] = useState(false);
  const requests = useQuery({ queryKey: rk.myRequests(schoolId, studentId ?? "self"), queryFn: () => fetchMyRequests(schoolId, studentId), ...base });

  if (requests.isPending) return <LoadingRows rows={1} />;
  if (requests.isError) return <ErrorNotice message={errorMessage(requests.error, t("loadFailed"))} onRetry={() => void requests.refetch()} />;
  // The API allows one open request per student.
  const waiting = requests.data.some((r) => r.status === "OPEN");
  return (
    <div className="flex flex-col gap-2">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h3 className="font-bold">{t("heading")}</h3>
        {waiting ? (
          <p className="text-sm text-muted-foreground">{t("waiting")}</p>
        ) : (
          <Button type="button" variant="outline" onClick={() => setAsking(true)} data-testid={`request-transcript-${schoolId}`}>
            <PlusIcon aria-hidden />
            {t("button")}
          </Button>
        )}
      </div>
      {requests.data.length === 0 ? (
        <p className="text-sm text-muted-foreground">{t("empty")}</p>
      ) : (
        <ul className="flex flex-col divide-y rounded-lg border">
          {requests.data.map((r) => (
            <li key={r.id} className="flex flex-col gap-0.5 px-4 py-3 text-sm">
              <span className="font-semibold">
                <PurposeName purpose={r.purpose} /> · {t(`status.${r.status}`)}
              </span>
              <span className="text-muted-foreground">
                {t("asked", { date: format(r.requestedAt) })}
                {r.decidedAt ? ` · ${t("answered", { date: format(r.decidedAt) })}` : ""}
              </span>
              {r.declineReason ? <span>{t(`decline.${r.declineReason}`)}</span> : null}
            </li>
          ))}
        </ul>
      )}
      {asking ? <RequestDialog schoolId={schoolId} studentId={studentId} onClose={() => setAsking(false)} /> : null}
    </div>
  );
}

function PurposeName({ purpose }: { purpose: TranscriptPurpose }) {
  const t = useTranslations("family.reportcards.purpose");
  return <>{t(purpose)}</>;
}

function RequestDialog({ schoolId, studentId, onClose }: { schoolId: string; studentId: string | undefined; onClose: () => void }) {
  const t = useTranslations("family.reportcards");
  const queryClient = useQueryClient();
  const keys = useKeyTracker();
  const [purpose, setPurpose] = useState("");
  const [missing, setMissing] = useState(false);
  const send = useMutation({
    gcTime: 0,
    mutationFn: (value: TranscriptPurpose) => requestTranscript(schoolId, studentId, value, keys.keyFor({ schoolId, studentId, value })),
    onSuccess: () => {
      keys.done();
      toast.success(t("request.sent"));
      onClose();
    },
    // Also after a 409 (a request is already open): the list shows it.
    onSettled: () => queryClient.invalidateQueries({ queryKey: rk.myRequests(schoolId, studentId ?? "self") }),
  });
  return (
    <FormDialog
      icon={FileBadgeIcon}
      title={t("request.title")}
      description={t("request.help")}
      submitLabel={t("request.send")}
      pending={send.isPending}
      error={send.error ? errorMessage(send.error, t("request.failed")) : null}
      onSubmit={() => {
        if (!purpose) return setMissing(true);
        send.mutate(purpose as TranscriptPurpose);
      }}
      onClose={onClose}
    >
      <SelectField
        label={t("request.purpose")}
        value={purpose}
        onChange={setPurpose}
        options={PURPOSES.map((v) => ({ value: v, label: t(`purpose.${v}`) }))}
        error={missing && !purpose ? t("request.purposeRequired") : null}
      />
    </FormDialog>
  );
}
