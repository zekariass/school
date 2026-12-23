"use client";

import { ShieldAlertIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useId } from "react";
import { Badge } from "@/components/ui/badge";
import { isDraftNotice } from "@/lib/tutor-inquiries/view";
import { cn } from "@/lib/utils";

/**
 * A published policy text of the country exactly as the API sent it: the family notice (before the first message and at
 * the top of every conversation) or the tutor terms. The words are the API's: nothing here writes, shortens or rewords
 * safety text. It is plain text (React escapes it; line breaks are kept, no links, no markup). The "draft" mark appears
 * when the API's version label says the text is a draft awaiting legal review.
 */
export function NoticeCard({
  title,
  content,
  versionLabel,
  lang,
  scroll = false,
  testId = "inquiry-notice",
  className,
}: {
  title: string;
  content: string;
  versionLabel: string;
  /** The language of the text as the API sent it (`languageCode`): it may differ from the page's, so screen readers and fonts need it. */
  lang?: string;
  /** A box with its own scroll for places where the text would push the form out of view (a dialog). */
  scroll?: boolean;
  testId?: string;
  className?: string;
}) {
  const t = useTranslations("tutorInquiries.notice");
  const headingId = useId();
  const draft = isDraftNotice({ versionLabel });
  return (
    <section lang={lang} aria-labelledby={headingId} className={cn("flex flex-col gap-2 rounded-lg border border-warning/50 bg-warning/10 p-4", className)} data-testid={testId}>
      <div className="flex flex-wrap items-center gap-2">
        <ShieldAlertIcon className="size-5 shrink-0 text-warning" aria-hidden />
        <h2 id={headingId} className="min-w-0 flex-1 text-base font-bold break-words">
          {title}
        </h2>
        {draft ? (
          <Badge variant="outline" data-testid="notice-draft">
            {t("draft")}
          </Badge>
        ) : null}
      </div>
      <div
        // A box that scrolls must be reachable by keyboard.
        {...(scroll ? { tabIndex: 0, role: "region", "aria-labelledby": headingId } : {})}
        className={cn("text-sm whitespace-pre-wrap [overflow-wrap:anywhere]", scroll && "max-h-52 overflow-y-auto rounded-lg bg-background/60 p-3 focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2 focus-visible:ring-offset-background focus-visible:outline-none")}
        dir="auto"
        data-testid={`${testId}-text`}
      >
        {content}
      </div>
    </section>
  );
}
