"use client";

import { Loader2Icon, SendIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useEffect, useRef, useState } from "react";
import { useProblemText } from "@/components/tutors/shared";
import { useUnsavedGuard } from "@/components/messaging/use-unsaved-guard";
import { Button } from "@/components/ui/button";
import { nearLimit, shouldSendOnKey } from "@/lib/messaging/composer";
import { afterSent, charCount, MESSAGE_MAX, newSendDraft, prepareSend, sendProblem, type SendDraft } from "@/lib/tutor-inquiries/view";
import { useSendInquiryMessage } from "./use-inquiries";

/**
 * A later message: plain text only (no images, no files, no scheduling, no editing: the API offers none in a tutor
 * conversation). The draft is this component's state only and is never stored; leaving with an unsent draft asks first.
 * The `clientMessageId` stays the same while the same text is retried (a request that did arrive is not stored twice) and is
 * renewed when the text changed. The API's refusals (a closed conversation, a rate limit) are shown in its own words.
 */
export function InquiryComposer({ inquiryId }: { inquiryId: string }) {
  const t = useTranslations("tutorInquiries.composer");
  const problemText = useProblemText();
  const [draft, setDraft] = useState<SendDraft>(() => newSendDraft());
  const field = useRef<HTMLTextAreaElement>(null);
  const latest = useRef(draft);
  useEffect(() => {
    latest.current = draft;
  });
  const send = useSendInquiryMessage(inquiryId);
  const length = charCount(draft.text.trim());
  const problem = sendProblem(draft.text);

  useUnsavedGuard(draft.text.trim().length > 0, t("draftWarning"));

  function submit() {
    if (send.isPending || problem) return;
    const prepared = prepareSend(draft);
    // Kept in state before the request goes out: a retry after a failure reuses the id.
    setDraft(prepared.draft);
    send.mutate(prepared.request, {
      onSuccess: () => {
        // Only what was sent is cleared, never words typed since.
        const current = latest.current;
        if (current.attempt !== null && current.attempt === current.text.trim()) setDraft(afterSent());
        field.current?.focus();
      },
    });
  }

  return (
    <form
      noValidate
      aria-label={t("label")}
      className="flex flex-col gap-2 rounded-2xl border bg-card p-3"
      onSubmit={(event) => {
        event.preventDefault();
        submit();
      }}
      data-testid="inquiry-composer"
    >
      <label htmlFor="inquiry-text" className="sr-only">
        {t("textLabel")}
      </label>
      <textarea
        id="inquiry-text"
        ref={field}
        value={draft.text}
        rows={2}
        placeholder={t("placeholder")}
        dir="auto"
        data-testid="inquiry-text"
        className="max-h-48 min-h-14 w-full resize-none rounded-xl border border-input bg-background px-3 py-2 text-base outline-none [field-sizing:content] focus-visible:border-ring focus-visible:ring-[3px] focus-visible:ring-ring/50"
        onChange={(event) => setDraft({ ...draft, text: event.target.value })}
        onKeyDown={(event) => {
          if (shouldSendOnKey({ key: event.key, shiftKey: event.shiftKey, isComposing: event.nativeEvent.isComposing })) {
            event.preventDefault();
            submit();
          }
        }}
      />
      <div className="flex flex-wrap items-center gap-2">
        <p className="text-xs text-muted-foreground" data-testid="inquiry-counter">
          {nearLimit(length, MESSAGE_MAX) ? t("counter", { count: length, max: MESSAGE_MAX }) : t("hint")}
        </p>
        <Button type="submit" disabled={send.isPending || problem !== null} className="ms-auto" data-testid="inquiry-send">
          {send.isPending ? <Loader2Icon className="animate-spin" aria-hidden /> : <SendIcon aria-hidden />}
          {t("send")}
        </Button>
      </div>
      {send.isError ? (
        <p role="alert" className="text-sm font-medium text-destructive" data-testid="inquiry-send-error">
          {problemText(send.error, t("failed"))}
        </p>
      ) : null}
    </form>
  );
}
