"use client";

import { FlagIcon, InfoIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { RelativeTime } from "@/components/feed/relative-time";
import { Button } from "@/components/ui/button";
import type { InquiryMessage } from "@/lib/tutor-inquiries/types";
import { messageText } from "@/lib/tutor-inquiries/view";
import { cn } from "@/lib/utils";

/**
 * The messages of a tutor conversation, oldest first. Every message is plain text (React escapes it; line breaks are kept; no
 * link is ever made of it, whatever it contains). A message a moderator hid shows a notice and never its text. The contact-details
 * notice is the API's own sentence (`noticeText`), shown to both sides under the message it belongs to. The sender is "you" or
 * the other side's label: never a name of a person who contacted a tutor.
 */
export function MessageList({
  messages,
  otherLabel,
  onReport,
}: {
  messages: readonly InquiryMessage[];
  /** What the other person is called: the tutor's public name for a family, "Parent" or "Learner" for the tutor. */
  otherLabel: string;
  onReport: (message: InquiryMessage) => void;
}) {
  const t = useTranslations("tutorInquiries.messages");
  return (
    <ol className="flex flex-col gap-3" aria-label={t("label")} data-testid="inquiry-messages">
      {messages.map((message) => {
        const text = messageText(message);
        return (
          <li key={message.id} className={cn("flex max-w-full flex-col gap-1", message.mine ? "items-end" : "items-start")} data-testid="inquiry-message" data-mine={message.mine ? "true" : "false"} data-status={message.status}>
            <p className="px-1 text-xs font-semibold text-muted-foreground">{message.mine ? t("you") : otherLabel}</p>
            <div className={cn("flex max-w-[92%] items-end gap-1 sm:max-w-[80%]", message.mine && "flex-row-reverse")}>
              <div
                className={cn(
                  "min-w-0 rounded-2xl px-3.5 py-2 shadow-xs",
                  text === null ? "border border-dashed text-muted-foreground italic" : message.mine ? "bg-primary text-primary-foreground" : "bg-muted text-foreground",
                )}
              >
                {text === null ? (
                  <p data-testid="inquiry-message-hidden">{t("hidden")}</p>
                ) : (
                  <p dir="auto" className="whitespace-pre-wrap [overflow-wrap:anywhere]" data-testid="inquiry-message-body">
                    {text}
                  </p>
                )}
                <p className="mt-1 text-[0.7rem] opacity-80">
                  <RelativeTime instant={message.sentAt} />
                </p>
              </div>
              {!message.mine && text !== null ? (
                <Button type="button" variant="ghost" size="icon" aria-label={t("report")} title={t("report")} onClick={() => onReport(message)} data-testid="inquiry-message-report">
                  <FlagIcon aria-hidden />
                </Button>
              ) : null}
            </div>
            {message.safetyNotice && message.noticeText ? (
              <p role="note" className="flex max-w-[92%] items-start gap-2 rounded-xl border border-warning/50 bg-warning/10 p-2.5 text-sm sm:max-w-[80%]" data-testid="inquiry-message-notice">
                <InfoIcon className="mt-0.5 size-4 shrink-0 text-warning" aria-hidden />
                <span dir="auto" className="[overflow-wrap:anywhere]">
                  {message.noticeText}
                </span>
              </p>
            ) : null}
          </li>
        );
      })}
    </ol>
  );
}
