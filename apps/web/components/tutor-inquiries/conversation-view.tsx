"use client";

import { ArrowLeftIcon, BanIcon, FlagIcon, LockIcon, MoreVerticalIcon, XCircleIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useEffect, useRef, useState } from "react";
import { ErrorNotice, LoadMore, LoadingRows } from "@/components/console/states";
import { useDocumentHidden } from "@/components/messaging/use-messaging";
import { NothingHere } from "@/components/moderation/nothing-here";
import { ReportDialog, type ReportTargetRef } from "@/components/moderation/report-dialog";
import { ConfirmDialog } from "@/components/school/confirm-dialog";
import { useProblemText } from "@/components/tutors/shared";
import { Button } from "@/components/ui/button";
import { DropdownMenu, DropdownMenuContent, DropdownMenuItem, DropdownMenuSeparator, DropdownMenuTrigger } from "@/components/ui/dropdown-menu";
import { Link } from "@/i18n/navigation";
import { ApiRequestError } from "@/lib/api-error";
import type { InquiryMessage, InquiryView } from "@/lib/tutor-inquiries/types";
import { closedNote, counterpartLabel, inquiryState, orderedMessages } from "@/lib/tutor-inquiries/view";
import { InquiryComposer } from "./inquiry-composer";
import { InquiryGate } from "./inquiry-gate";
import { MessageList } from "./message-list";
import { NoticeCard } from "./notice-card";
import { StatusPill, useCounterpartText } from "./inquiry-parts";
import { useBlockInquiryPerson, useCloseInquiry, useInquiry, useInquiryMessages, useMarkInquiryRead } from "./use-inquiries";

/** One tutor conversation. A 404 is "nothing here" (a child's account, somebody else's inquiry, a directory that is off). */
export function ConversationView({ inquiryId }: { inquiryId: string }) {
  return <InquiryGate>{() => <Conversation inquiryId={inquiryId} />}</InquiryGate>;
}

type Dialog = { kind: "close" } | { kind: "block" } | { kind: "report"; target: ReportTargetRef };

function Conversation({ inquiryId }: { inquiryId: string }) {
  const t = useTranslations("tutorInquiries");
  const problemText = useProblemText();
  const inquiry = useInquiry(inquiryId);
  const messages = useInquiryMessages(inquiryId);

  if (inquiry.error instanceof ApiRequestError && inquiry.error.status === 404) return <NothingHere homeHref="/tutor-inquiries" />;
  if (inquiry.isError && !inquiry.data) return <ErrorNotice message={problemText(inquiry.error, t("loadFailed"))} onRetry={() => void inquiry.refetch()} />;
  if (!inquiry.data) return <LoadingRows rows={4} />;
  return <Body view={inquiry.data} messagesQuery={messages} inquiryId={inquiryId} />;
}

function Body({ view, messagesQuery, inquiryId }: { view: InquiryView; messagesQuery: ReturnType<typeof useInquiryMessages>; inquiryId: string }) {
  const t = useTranslations("tutorInquiries");
  const problemText = useProblemText();
  const [dialog, setDialog] = useState<Dialog | null>(null);
  const summary = view.summary;
  const state = inquiryState(view);
  const label = useCounterpartText(counterpartLabel(summary));
  const messages = orderedMessages(messagesQuery.data?.pages);
  const close = useCloseInquiry(inquiryId);
  const block = useBlockInquiryPerson(inquiryId);
  const markRead = useMarkInquiryRead(inquiryId);
  const hidden = useDocumentHidden();
  const loaded = messagesQuery.isSuccess;
  const tutorId = summary.myRole === "INQUIRER" ? summary.counterpart.tutorId : undefined;

  // Reading marks the conversation read, once per change and only while the tab is visible.
  const marked = useRef("");
  useEffect(() => {
    const key = `${summary.unread}|${summary.lastMessageAt ?? ""}`;
    if (summary.unread > 0 && loaded && !hidden && marked.current !== key && !markRead.isPending) {
      marked.current = key;
      markRead.mutate();
    }
  }, [summary.unread, summary.lastMessageAt, loaded, hidden, markRead]);

  // The newest message is in view when the conversation opens and when a new one arrives.
  const bottom = useRef<HTMLDivElement>(null);
  const count = messages.length;
  useEffect(() => {
    if (count > 0) bottom.current?.scrollIntoView({ block: "end" });
  }, [count]);

  return (
    <div className="flex flex-col gap-4" data-testid="inquiry-conversation" data-state={state}>
      <Button asChild variant="ghost" className="min-h-11 self-start">
        <Link href="/tutor-inquiries">
          <ArrowLeftIcon className="size-4 rtl:rotate-180" aria-hidden />
          {t("back")}
        </Link>
      </Button>

      <header className="flex flex-wrap items-start justify-between gap-3">
        <div className="flex min-w-0 flex-col gap-1">
          <h1 className="text-2xl font-bold break-words" data-testid="inquiry-title">
            {label}
          </h1>
          <p className="flex flex-wrap items-center gap-2 text-sm text-muted-foreground">
            <StatusPill summary={summary} state={state} />
            <span>{t(`ageBand.${summary.ageBand}`)}</span>
            {summary.subjectName ? <span>· {summary.subjectName}</span> : null}
          </p>
        </div>
        {view.canClose || view.canBlock || tutorId ? (
          <DropdownMenu>
            <DropdownMenuTrigger asChild>
              <Button type="button" variant="outline" size="icon" aria-label={t("conversation.more")} data-testid="inquiry-menu">
                <MoreVerticalIcon aria-hidden />
              </Button>
            </DropdownMenuTrigger>
            <DropdownMenuContent align="end" className="min-w-52">
              {view.canClose ? (
                <DropdownMenuItem onSelect={() => setDialog({ kind: "close" })} data-testid="inquiry-close">
                  <XCircleIcon aria-hidden />
                  {t("conversation.close")}
                </DropdownMenuItem>
              ) : null}
              {tutorId ? (
                <DropdownMenuItem onSelect={() => setDialog({ kind: "report", target: { type: "TUTOR_PROFILE", id: tutorId } })} data-testid="inquiry-report-tutor">
                  <FlagIcon aria-hidden />
                  {t("conversation.reportTutor")}
                </DropdownMenuItem>
              ) : null}
              {view.canBlock ? (
                <>
                  <DropdownMenuSeparator />
                  <DropdownMenuItem variant="destructive" onSelect={() => setDialog({ kind: "block" })} data-testid="inquiry-block">
                    <BanIcon aria-hidden />
                    {t("conversation.block")}
                  </DropdownMenuItem>
                </>
              ) : null}
            </DropdownMenuContent>
          </DropdownMenu>
        ) : null}
      </header>

      {view.safetyNotice ? <NoticeCard title={view.safetyNotice.title} content={view.safetyNotice.content} versionLabel={view.safetyNotice.versionLabel} lang={view.safetyNotice.languageCode} testId="inquiry-safety-notice" /> : null}

      {messagesQuery.isError && messages.length === 0 ? <ErrorNotice message={problemText(messagesQuery.error, t("messagesFailed"))} onRetry={() => void messagesQuery.refetch()} /> : null}
      {messagesQuery.isPending ? <LoadingRows rows={3} /> : null}
      <LoadMore hasMore={messagesQuery.hasNextPage} loading={messagesQuery.isFetchingNextPage} onClick={() => void messagesQuery.fetchNextPage()} />
      {messages.length > 0 ? <MessageList messages={messages} otherLabel={label} onReport={(message: InquiryMessage) => setDialog({ kind: "report", target: { type: "MESSAGE", id: message.id } })} /> : null}
      <div ref={bottom} />

      {state === "open" ? <InquiryComposer inquiryId={inquiryId} /> : null}
      {state === "readOnly" ? (
        <p role="status" className="flex items-start gap-2 rounded-2xl border bg-card p-3 text-sm" data-testid="inquiry-readonly">
          <LockIcon className="mt-0.5 size-4 shrink-0" aria-hidden />
          {t("conversation.readOnly")}
        </p>
      ) : null}
      {state === "closed" ? (
        <p role="status" className="flex items-start gap-2 rounded-2xl border bg-card p-3 text-sm" data-testid="inquiry-closed">
          <LockIcon className="mt-0.5 size-4 shrink-0" aria-hidden />
          {t(`conversation.${closedNote(summary)}`)}
        </p>
      ) : null}

      {dialog?.kind === "close" ? (
        <ConfirmDialog
          title={t("conversation.closeTitle")}
          description={t("conversation.closeBody")}
          confirmLabel={t("conversation.close")}
          destructive={false}
          pending={close.isPending}
          error={close.isError ? problemText(close.error, t("actionFailed")) : null}
          onClose={() => {
            close.reset();
            setDialog(null);
          }}
          onConfirm={() => close.mutate(undefined, { onSuccess: () => setDialog(null) })}
        />
      ) : null}
      {dialog?.kind === "block" ? (
        <ConfirmDialog
          title={t("conversation.blockTitle")}
          description={t("conversation.blockBody")}
          confirmLabel={t("conversation.block")}
          pending={block.isPending}
          error={block.isError ? problemText(block.error, t("actionFailed")) : null}
          onClose={() => {
            block.reset();
            setDialog(null);
          }}
          onConfirm={() => block.mutate(undefined, { onSuccess: () => setDialog(null) })}
        />
      ) : null}
      {dialog?.kind === "report" ? <ReportDialog target={dialog.target} platform onClose={() => setDialog(null)} /> : null}
    </div>
  );
}
