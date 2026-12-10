"use client";

import { useMutation } from "@tanstack/react-query";
import { EyeIcon, Loader2Icon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { RelativeTime } from "@/components/feed/relative-time";
import { Button } from "@/components/ui/button";
import { Textarea } from "@/components/ui/textarea";
import { ApiRequestError } from "@/lib/api-error";
import { errorMessage } from "@/lib/console/errors";
import { caseReadTutorInquiry } from "@/lib/tutor-inquiries/queries";
import type { CaseRead, CaseReadMessage } from "@/lib/tutor-inquiries/types";
import { CASE_REASON_MAX, CASE_REASON_MIN, charCount, checkCaseReason, messageText } from "@/lib/tutor-inquiries/view";
import { knownOr } from "@/lib/moderation/view";
import { cn } from "@/lib/utils";

const NOTICE_KINDS = ["PHONE", "EMAIL", "LINK", "CONTACT", "PAYMENT"] as const;
const INQUIRY_STATUSES = ["OPEN", "REPLIED", "CLOSED", "BLOCKED", "OTHER"] as const;
const MESSAGE_STATUSES = ["SENT", "EDITED", "HIDDEN", "DELETED", "OTHER"] as const;

/**
 * The case-bound read of a tutor conversation (`POST /platform/tutor-inquiries/conversations/{id}/case-read`): the only way a
 * person outside the conversation reads it. It is asked for only when the moderator types a reason (10 to 300 characters,
 * stored in the audit log with the case: the form says never to paste message content into it) and presses the button; every
 * call is recorded and limited to 30 an hour. Nothing is cached (`gcTime` 0): what was read lives in this component's state and
 * goes when the panel is left. Text is shown as text (no links, no markup); nothing here goes to a URL, storage, the title, a
 * toast or a log.
 */
export function TutorCaseRead({ caseId, conversationId, targetId }: { caseId: string; conversationId: string; /** The reported message, when the case is about one: it is marked in the conversation. */ targetId?: string }) {
  const t = useTranslations("moderation.tutorRead");
  const [reason, setReason] = useState("");
  const [asked, setAsked] = useState<string | null>(null);
  const [pages, setPages] = useState<CaseRead[]>([]);
  const check = checkCaseReason(reason);
  const read = useMutation({
    gcTime: 0,
    mutationFn: (vars: { reason: string; cursor?: string }) => caseReadTutorInquiry(conversationId, { caseId, reason: vars.reason, ...(vars.cursor ? { cursor: vars.cursor } : {}) }),
    onSuccess: (data, vars) => {
      setAsked(vars.reason);
      setPages((current) => (vars.cursor ? [...current, data] : [data]));
    },
  });
  const last = pages.at(-1);
  const remaining = CASE_REASON_MAX - charCount(reason.trim());
  const error = read.isError ? read.error : null;
  const missing = error instanceof ApiRequestError && error.status === 404;

  return (
    <div className="flex flex-col gap-3" data-testid="tutor-case-read">
      <p className="text-sm">{t("intro")}</p>
      {pages.length === 0 ? (
        <form
          noValidate
          className="flex flex-col gap-2"
          onSubmit={(event) => {
            event.preventDefault();
            if (check.ok && !read.isPending) read.mutate({ reason: check.reason });
          }}
        >
          <label htmlFor="tutor-case-reason" className="text-sm font-medium">
            {t("reasonLabel")}
          </label>
          <Textarea id="tutor-case-reason" rows={3} value={reason} onChange={(event) => setReason(event.target.value)} aria-describedby="tutor-case-reason-hint" className="[field-sizing:fixed] [overflow-wrap:anywhere]" data-testid="tutor-case-reason" />
          <p id="tutor-case-reason-hint" className={cn("text-sm", remaining < 0 ? "font-medium text-destructive" : "text-muted-foreground")}>
            {remaining < 0 ? t("reasonLong", { max: CASE_REASON_MAX }) : t("reasonHint", { min: CASE_REASON_MIN, max: CASE_REASON_MAX })}
          </p>
          <div>
            <Button type="submit" disabled={!check.ok || read.isPending} data-testid="tutor-case-read-button">
              {read.isPending ? <Loader2Icon className="animate-spin" aria-hidden /> : <EyeIcon aria-hidden />}
              {t("read")}
            </Button>
          </div>
        </form>
      ) : null}

      {error ? (
        <div role="alert" className="rounded-xl bg-destructive/10 p-3 text-sm font-medium text-destructive" data-testid="tutor-case-read-error">
          <p>{missing ? t("gone") : errorMessage(error, t("failed"))}</p>
          {error instanceof ApiRequestError && error.status === 429 && error.retryAfter ? <p>{t("retryAfter", { seconds: error.retryAfter })}</p> : null}
        </div>
      ) : null}

      {pages[0] ? <Header page={pages[0]} /> : null}
      {pages.length > 0 ? <CaseReadMessages pages={pages} inquirerRole={pages[0]?.inquirerRole ?? "PARENT"} targetId={targetId} /> : null}
      {last?.nextCursor && asked ? (
        <div>
          <Button type="button" variant="outline" disabled={read.isPending} onClick={() => read.mutate({ reason: asked, cursor: last.nextCursor })} data-testid="tutor-case-read-older">
            {t("older")}
          </Button>
          <p className="mt-1 text-xs text-muted-foreground">{t("olderHint")}</p>
        </div>
      ) : null}
    </div>
  );
}

function Header({ page }: { page: CaseRead }) {
  const t = useTranslations("moderation.tutorRead");
  const ta = useTranslations("tutorInquiries");
  return (
    <p className="flex flex-wrap items-center gap-2 text-sm" data-testid="tutor-case-header">
      <span className="rounded-full bg-secondary px-2 py-0.5 text-xs font-semibold">{ta(`role.${page.inquirerRole}`)}</span>
      <span>{ta(`ageBand.${page.ageBand}`)}</span>
      <span className="text-muted-foreground">· {t(`inquiryStatus.${knownOr(page.status, INQUIRY_STATUSES, "OTHER")}`)}</span>
    </p>
  );
}

export function CaseReadMessages({ pages, inquirerRole, targetId }: { pages: readonly CaseRead[]; inquirerRole: "PARENT" | "LEARNER"; targetId?: string }) {
  const t = useTranslations("moderation.tutorRead");
  const ta = useTranslations("tutorInquiries");
  // Every page is older than the one before; each page is newest first.
  const seen = new Set<string>();
  const ordered: CaseReadMessage[] = [];
  for (const page of [...pages].reverse()) {
    for (const message of [...page.items].reverse()) {
      if (!seen.has(message.id)) {
        seen.add(message.id);
        ordered.push(message);
      }
    }
  }
  if (ordered.length === 0) return <p className="text-sm text-muted-foreground">{t("none")}</p>;
  return (
    <ol className="flex flex-col gap-2" aria-label={t("messages")} data-testid="tutor-case-messages">
      {ordered.map((message) => {
        const kinds = message.noticeKinds.filter((kind): kind is (typeof NOTICE_KINDS)[number] => (NOTICE_KINDS as readonly string[]).includes(kind));
        const text = messageText({ body: message.body, status: "SENT" });
        return (
          <li
            key={message.id}
            className={cn("flex flex-col gap-1 rounded-xl border p-3", message.id === targetId ? "border-primary bg-primary/5" : "bg-background")}
            data-testid="tutor-case-message"
            data-status={message.status}
            data-reported={message.id === targetId ? "true" : "false"}
          >
            <p className="flex flex-wrap items-center gap-x-2 gap-y-1 text-sm">
              <span className="font-semibold">{message.senderRole === "TUTOR" ? ta("role.TUTOR") : ta(`role.${inquirerRole}`)}</span>
              {message.id === targetId ? <span className="rounded-full bg-primary/10 px-2 py-0.5 text-xs font-semibold text-primary" data-testid="tutor-case-reported">{t("reportedMessage")}</span> : null}
              {message.status !== "SENT" ? <span className="rounded-full bg-secondary px-2 py-0.5 text-xs font-semibold">{t(`messageStatus.${knownOr(message.status, MESSAGE_STATUSES, "OTHER")}`)}</span> : null}
              {kinds.map((kind) => (
                <span key={kind} className="rounded-full border border-warning/60 bg-warning/10 px-2 py-0.5 text-xs font-semibold">
                  {t(`notice.${kind}`)}
                </span>
              ))}
              <RelativeTime instant={message.sentAt} className="text-xs text-muted-foreground" />
            </p>
            {text !== null && text.length > 0 ? (
              <p dir="auto" className="whitespace-pre-wrap [overflow-wrap:anywhere]" data-testid="tutor-case-text">
                {text}
              </p>
            ) : null}
          </li>
        );
      })}
    </ol>
  );
}
