"use client";

import type { QueryKey } from "@tanstack/react-query";
import { FolderOpenIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { EmptyNotice, ErrorNotice, LoadingRows, LoadMore } from "@/components/console/states";
import { StudentAvatar } from "@/components/school/student-avatar";
import { Link } from "@/i18n/navigation";
import { errorMessage } from "@/lib/console/errors";
import type { PageLike } from "@/lib/feed/pages";
import type { PortfolioCollection } from "@/lib/portfolio/queries";
import { StatusBadge, VisibilityBadge } from "./badges";
import { usePortfolioPages } from "./use-portfolio";

/** One collection in a list: its title, state, audience, kind and how many pieces the viewer may see in it. */
export function CollectionCard({ collection, href, showStudent = false }: { collection: PortfolioCollection; href: string; showStudent?: boolean }) {
  const t = useTranslations("school.portfolio.collections");
  const name = collection.student.displayName;
  return (
    <li>
      <Link
        href={href}
        className="flex h-full gap-3 rounded-lg border bg-card p-3 transition-colors hover:bg-accent/40 focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2 focus-visible:ring-offset-background focus-visible:outline-none"
        data-testid="portfolio-collection-card"
        data-collection-id={collection.id}
        data-status={collection.status}
      >
        <span className="grid size-16 shrink-0 place-items-center rounded-md bg-muted text-muted-foreground">
          <FolderOpenIcon className="size-7" aria-hidden />
        </span>
        <span className="flex min-w-0 flex-1 flex-col gap-1.5">
          <span className="line-clamp-2 text-base font-bold break-words">{collection.title?.trim() || t("untitled")}</span>
          {showStudent && name ? (
            <span className="flex items-center gap-2 text-sm text-muted-foreground">
              <StudentAvatar id={collection.student.studentId} name={name} mediaId={collection.student.avatar?.id} config={collection.student.avatarConfig} size={20} />
              <span className="min-w-0 truncate">{name}</span>
            </span>
          ) : null}
          <span className="flex flex-wrap items-center gap-1.5">
            <StatusBadge status={collection.status} />
            <VisibilityBadge visibility={collection.effectiveVisibility} />
          </span>
          <span className="flex flex-wrap items-center gap-x-3 text-xs text-muted-foreground">
            <span>{t(`types.${collection.collectionType}`)}</span>
            <span>{t("itemCount", { count: collection.itemCount ?? 0 })}</span>
          </span>
          {collection.status === "CHANGES_REQUESTED" ? <span className="text-sm font-medium">{t("changesAsked")}</span> : null}
        </span>
      </Link>
    </li>
  );
}

/** A paged list of collections from one of the API's list endpoints, exactly as it answers. */
export function CollectionList({
  queryKey,
  fetchPage,
  collectionHref,
  showStudent,
  emptyText,
  failedText,
  enabled = true,
  testId,
}: {
  queryKey: QueryKey;
  fetchPage: (cursor?: string) => Promise<PageLike<PortfolioCollection>>;
  collectionHref: (collection: PortfolioCollection) => string;
  showStudent?: boolean;
  emptyText: string;
  failedText: string;
  enabled?: boolean;
  testId?: string;
}) {
  const { query, items } = usePortfolioPages<PortfolioCollection>(queryKey, fetchPage, enabled);
  if (query.isPending) return enabled ? <LoadingRows rows={2} /> : null;
  if (query.isError) return <ErrorNotice message={errorMessage(query.error, failedText)} onRetry={() => void query.refetch()} />;
  if (items.length === 0) return <EmptyNotice icon={FolderOpenIcon}>{emptyText}</EmptyNotice>;
  return (
    <div className="flex flex-col gap-3" data-testid={testId}>
      <ul className="grid gap-3 md:grid-cols-2">
        {items.map((collection) => (
          <CollectionCard key={collection.id} collection={collection} href={collectionHref(collection)} showStudent={showStudent} />
        ))}
      </ul>
      <LoadMore hasMore={!!query.hasNextPage} loading={query.isFetchingNextPage} onClick={() => void query.fetchNextPage()} />
    </div>
  );
}
