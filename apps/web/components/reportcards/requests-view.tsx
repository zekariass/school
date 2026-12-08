"use client";

import { useInfiniteQuery, useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { InboxIcon, XIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useMemo, useState } from "react";
import { toast } from "sonner";
import { useFormatInstant } from "@/components/calendar-preference";
import { EmptyNotice, ErrorNotice, LoadingRows, LoadMore } from "@/components/console/states";
import { SelectField } from "@/components/school/fields";
import { FormDialog } from "@/components/school/form-dialog";
import { useSchool } from "@/components/school/school-context";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card, CardContent } from "@/components/ui/card";
import { errorMessage } from "@/lib/console/errors";
import { mergePages, nextCursorOf } from "@/lib/feed/pages";
import {
  DECLINE_REASONS,
  declineRequest,
  DOCUMENTS_GC_MS,
  fetchDocument,
  fetchRequests,
  REQUEST_STATUSES,
  rk,
  type DeclineReason,
  type DocumentCapabilities,
  type RequestStatus,
  type TranscriptRequest,
} from "@/lib/reportcards/queries";
import { TranscriptDialog } from "./transcript-dialog";

/** The transcripts families asked for: prepare one, or decline with a reason code. */
export function RequestsView({ caps }: { caps: DocumentCapabilities }) {
  const t = useTranslations("school.reportcards");
  const { school } = useSchool();
  const [status, setStatus] = useState<string>("OPEN");
  const [preparing, setPreparing] = useState<TranscriptRequest | null>(null);
  const [declining, setDeclining] = useState<TranscriptRequest | null>(null);
  const query = useInfiniteQuery({
    queryKey: rk.requests(school.id, status || "all"),
    queryFn: ({ pageParam }) => fetchRequests(school.id, (status || undefined) as RequestStatus | undefined, pageParam),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => nextCursorOf(last),
    gcTime: DOCUMENTS_GC_MS,
    retry: false,
    staleTime: 20_000,
  });
  const items = useMemo(() => mergePages<TranscriptRequest>(query.data?.pages), [query.data]);

  return (
    <div className="flex max-w-4xl flex-col gap-4" data-testid="requests-view">
      <SelectField
        label={t("filters.status")}
        value={status}
        onChange={setStatus}
        noneLabel={t("filters.allStatuses")}
        options={REQUEST_STATUSES.map((v) => ({ value: v, label: t(`requests.status.${v}`) }))}
        className="max-w-xs"
      />
      {query.isPending ? (
        <LoadingRows rows={3} />
      ) : query.isError ? (
        <ErrorNotice message={errorMessage(query.error, t("loadFailed"))} onRetry={() => void query.refetch()} />
      ) : items.length === 0 ? (
        <EmptyNotice icon={InboxIcon}>{t("requests.empty")}</EmptyNotice>
      ) : (
        <>
          <ul className="flex flex-col gap-3">
            {items.map((request) => (
              <li key={request.id}>
                <RequestRow request={request} caps={caps} onPrepare={() => setPreparing(request)} onDecline={() => setDeclining(request)} />
              </li>
            ))}
          </ul>
          <LoadMore hasMore={query.hasNextPage} loading={query.isFetchingNextPage} onClick={() => void query.fetchNextPage()} />
        </>
      )}
      {preparing ? (
        <TranscriptDialog
          caps={caps}
          student={{ id: preparing.studentId, name: preparing.studentName ?? t("registry.unknownStudent") }}
          purpose={preparing.purpose}
          requestId={preparing.id}
          onClose={() => setPreparing(null)}
        />
      ) : null}
      {declining ? <DeclineDialog request={declining} onClose={() => setDeclining(null)} /> : null}
    </div>
  );
}

export function RequestRow({
  request,
  caps,
  onPrepare,
  onDecline,
}: {
  request: TranscriptRequest;
  caps: DocumentCapabilities;
  onPrepare: () => void;
  onDecline: () => void;
}) {
  const t = useTranslations("school.reportcards");
  const { school } = useSchool();
  const format = useFormatInstant();
  const open = request.status === "OPEN";
  // The request does not say how its transcript stands, so it is read: one that waits for its signature needs no second one.
  const prepared = useQuery({
    queryKey: rk.document(school.id, request.documentId ?? "none"),
    queryFn: () => fetchDocument(school.id, request.documentId!),
    enabled: open && !!request.documentId,
    gcTime: DOCUMENTS_GC_MS,
    retry: false,
  });
  const waiting = prepared.data?.status === "PENDING_SIGNATURE";
  return (
    <Card className="shadow-sm" data-testid={`request-${request.id}`}>
      <CardContent className="flex flex-col gap-3 px-4 py-4">
        <div className="flex flex-wrap items-start justify-between gap-2">
          <div className="min-w-0">
            <h2 className="font-bold break-words">{request.studentName ?? t("registry.unknownStudent")}</h2>
            <p className="text-sm font-medium">{t(`purpose.${request.purpose}`)}</p>
            <p className="text-sm text-muted-foreground">
              {t("requests.asked", { date: format(request.requestedAt) })}
              {request.decidedAt ? ` · ${t("requests.answered", { date: format(request.decidedAt) })}` : ""}
              {request.declineReason ? ` · ${t(`requests.decline.reasons.${request.declineReason}`)}` : ""}
            </p>
          </div>
          <Badge variant={open ? "secondary" : "outline"}>{t(`requests.status.${request.status}`)}</Badge>
        </div>
        {open && waiting ? <p className="text-sm text-muted-foreground">{t("requests.waitingSignature")}</p> : null}
        {open ? (
          <div className="flex flex-wrap gap-2">
            {caps.readyToIssue && !waiting && !(request.documentId && prepared.isPending) ? (
              <Button type="button" size="sm" onClick={onPrepare} data-testid="request-prepare">
                {t("transcript.prepare")}
              </Button>
            ) : null}
            <Button type="button" size="sm" variant="ghost" onClick={onDecline} data-testid="request-decline">
              <XIcon aria-hidden />
              {t("requests.decline.button")}
            </Button>
          </div>
        ) : null}
      </CardContent>
    </Card>
  );
}

function DeclineDialog({ request, onClose }: { request: TranscriptRequest; onClose: () => void }) {
  const t = useTranslations("school.reportcards");
  const { school } = useSchool();
  const queryClient = useQueryClient();
  const [reason, setReason] = useState("");
  const [missing, setMissing] = useState(false);
  const decline = useMutation({
    gcTime: 0,
    mutationFn: (code: DeclineReason) => declineRequest(school.id, request.id, code),
    onSuccess: () => {
      toast.success(t("requests.decline.done"));
      onClose();
      return queryClient.invalidateQueries({ queryKey: rk.school(school.id) });
    },
  });
  return (
    <FormDialog
      icon={XIcon}
      title={t("requests.decline.title")}
      description={t("requests.decline.body")}
      submitLabel={t("requests.decline.button")}
      pending={decline.isPending}
      error={decline.error ? errorMessage(decline.error, t("actions.failed")) : null}
      onSubmit={() => {
        if (!reason) return setMissing(true);
        decline.mutate(reason as DeclineReason);
      }}
      onClose={onClose}
    >
      <p className="text-sm font-semibold break-words">{request.studentName}</p>
      <SelectField
        label={t("requests.decline.reason")}
        value={reason}
        onChange={setReason}
        options={DECLINE_REASONS.map((v) => ({ value: v, label: t(`requests.decline.reasons.${v}`) }))}
        error={missing && !reason ? t("requests.decline.reasonRequired") : null}
      />
    </FormDialog>
  );
}
