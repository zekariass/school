"use client";

import { BanIcon, MessagesSquareIcon, SearchIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { EmptyNotice, ErrorNotice, LoadMore, LoadingRows } from "@/components/console/states";
import { RelativeTime } from "@/components/feed/relative-time";
import { PageHeader } from "@/components/school/page-header";
import { useProblemText } from "@/components/tutors/shared";
import { Button } from "@/components/ui/button";
import { Link } from "@/i18n/navigation";
import { unreadBadge } from "@/lib/messaging/inbox";
import type { InboxRole, InquiryCapabilities, InquirySummary } from "@/lib/tutor-inquiries/types";
import { counterpartLabel, inboxSides } from "@/lib/tutor-inquiries/view";
import { InquiryGate } from "./inquiry-gate";
import { StatusPill, useCounterpartText } from "./inquiry-parts";
import { useInquiryBlocks, useInquiryInbox, useLiftInquiryBlock } from "./use-inquiries";

/**
 * The inbox of tutor inquiries: the same page for a family and for a tutor, and for a person who is both. The lists the API
 * serves come from `GET /tutor-inquiries/capabilities` (`mayInquire`, `isTutor`); each row shows the role label ("Parent" or
 * "Learner" for a tutor, the tutor's public name for a family), the age band, the subject, where it stands and what is
 * unread: never a name of anybody who contacted a tutor and never a preview of the words.
 */
export function InquiryInbox() {
  return <InquiryGate>{(capabilities) => <Inbox capabilities={capabilities} />}</InquiryGate>;
}

function Inbox({ capabilities }: { capabilities: InquiryCapabilities }) {
  const t = useTranslations("tutorInquiries");
  const sides = inboxSides(capabilities);
  return (
    <div className="flex flex-col gap-6" data-testid="inquiry-inbox">
      <PageHeader
        icon={MessagesSquareIcon}
        title={t("title")}
        description={t("subtitle")}
        actions={
          capabilities.mayInquire ? (
            <Button asChild variant="outline">
              <Link href="/tutor-directory">
                <SearchIcon aria-hidden />
                {t("findTutor")}
              </Link>
            </Button>
          ) : undefined
        }
      />
      {sides.map((side) => (
        <Side key={side} role={side} heading={sides.length > 1} />
      ))}
      <BlocksCard />
    </div>
  );
}

function Side({ role, heading }: { role: InboxRole; heading: boolean }) {
  const t = useTranslations("tutorInquiries");
  const problemText = useProblemText();
  const inbox = useInquiryInbox(role);
  const items = (inbox.data?.pages ?? []).flatMap((page) => page.items);
  return (
    <section aria-label={t(`sides.${role}`)} className="flex flex-col gap-3" data-testid={`inquiry-side-${role}`}>
      {heading ? <h2 className="text-lg font-bold">{t(`sides.${role}`)}</h2> : null}
      {inbox.isPending ? <LoadingRows rows={3} /> : null}
      {inbox.isError ? <ErrorNotice message={problemText(inbox.error, t("loadFailed"))} onRetry={() => void inbox.refetch()} /> : null}
      {inbox.data && items.length === 0 ? (
        <EmptyNotice
          icon={MessagesSquareIcon}
          action={
            role === "INQUIRER" ? (
              <Button asChild variant="outline">
                <Link href="/tutor-directory">{t("findTutor")}</Link>
              </Button>
            ) : undefined
          }
        >
          {t(`empty.${role}`)}
        </EmptyNotice>
      ) : null}
      {items.length > 0 ? (
        <ul className="flex flex-col gap-2">
          {items.map((summary) => (
            <li key={summary.id}>
              <Row summary={summary} />
            </li>
          ))}
        </ul>
      ) : null}
      <LoadMore hasMore={inbox.hasNextPage} loading={inbox.isFetchingNextPage} onClick={() => void inbox.fetchNextPage()} />
    </section>
  );
}

function Row({ summary }: { summary: InquirySummary }) {
  const t = useTranslations("tutorInquiries");
  const label = useCounterpartText(counterpartLabel(summary));
  const badge = unreadBadge(summary.unread);
  return (
    <Link
      href={`/tutor-inquiries/${summary.id}`}
      className="flex min-h-14 flex-wrap items-center gap-x-3 gap-y-1 rounded-md border bg-card p-3 hover:bg-accent/50 focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2 focus-visible:ring-offset-background focus-visible:outline-none"
      data-testid="inquiry-row"
    >
      <span className="flex min-w-0 flex-1 flex-col gap-0.5">
        <span className="flex flex-wrap items-center gap-2">
          <span className={summary.unread > 0 ? "font-bold break-words" : "font-semibold break-words"}>{label}</span>
          <StatusPill summary={summary} />
        </span>
        <span className="text-sm text-muted-foreground">
          {t(`ageBand.${summary.ageBand}`)}
          {summary.subjectName ? ` · ${summary.subjectName}` : ""}
        </span>
      </span>
      {summary.lastMessageAt ? <RelativeTime instant={summary.lastMessageAt} className="text-xs text-muted-foreground" /> : null}
      {badge ? (
        <span className="grid min-w-6 place-items-center rounded-full bg-destructive px-1.5 text-xs leading-6 font-bold text-destructive-foreground" aria-label={t("unread", { count: summary.unread })} data-testid="inquiry-unread">
          {badge}
        </span>
      ) : null}
    </Link>
  );
}

/** The blocks this person made (the other person by role label only), each with a way to lift it. Nothing when there are none. */
function BlocksCard() {
  const t = useTranslations("tutorInquiries.blocks");
  const problemText = useProblemText();
  const blocks = useInquiryBlocks(true);
  const lift = useLiftInquiryBlock();
  const items = blocks.data ?? [];
  if (items.length === 0 && !blocks.isError) return null;
  return (
    <section aria-label={t("title")} className="flex flex-col gap-3 rounded-lg border bg-card p-4" data-testid="inquiry-blocks">
      <h2 className="flex items-center gap-2 text-lg font-bold">
        <BanIcon className="size-5 text-brand" aria-hidden />
        {t("title")}
      </h2>
      <p className="text-sm text-muted-foreground">{t("hint")}</p>
      {blocks.isError ? <ErrorNotice message={problemText(blocks.error, t("loadFailed"))} onRetry={() => void blocks.refetch()} /> : null}
      <ul className="flex flex-col gap-2">
        {items.map((block) => (
          <li key={block.id} className="flex flex-wrap items-center justify-between gap-2 rounded-lg border p-3" data-testid="inquiry-block-row">
            <span className="flex flex-col">
              <span className="font-medium">{t(`role.${block.blockedRole === "PARENT" || block.blockedRole === "LEARNER" ? block.blockedRole : "TUTOR"}`)}</span>
              <RelativeTime instant={block.createdAt} className="text-xs text-muted-foreground" />
            </span>
            <Button type="button" variant="outline" disabled={lift.isPending} onClick={() => lift.mutate(block.id)} data-testid="inquiry-unblock">
              {t("lift")}
            </Button>
          </li>
        ))}
      </ul>
      {lift.isError ? (
        <p role="alert" className="text-sm font-medium text-destructive">
          {problemText(lift.error, t("liftFailed"))}
        </p>
      ) : null}
    </section>
  );
}
