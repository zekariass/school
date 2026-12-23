"use client";

import { ChevronRightIcon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useState } from "react";
import { EmptyNotice, ErrorNotice, LoadMore, LoadingRows } from "@/components/console/states";
import { errorMessage } from "@/lib/console/errors";
import type { BrowseSource } from "@/lib/curriculum/source";
import { objectiveLine, pickText } from "@/lib/curriculum/text";
import type { Objective, Topic } from "@/lib/curriculum/types";
import { cn } from "@/lib/utils";
import { useObjectives, useTopics } from "./use-curriculum";

/** The words of an objective: its code (when it has one) and its description in the viewer's language. */
export function ObjectiveText({ objective, className }: { objective: Pick<Objective, "code" | "description">; className?: string }) {
  const locale = useLocale();
  const { code, text } = objectiveLine(objective, locale);
  return (
    <span className={cn("min-w-0 flex-1 text-sm", className)}>
      {code ? <span className="me-2 font-mono text-xs font-semibold">{code}</span> : null}
      {text}
    </span>
  );
}

export interface TreeNames {
  subject(id: string): string;
  level(id: string): string;
}

/**
 * The topics of a version as a tree that opens one node at a time (a node asks for its sub-topics and objectives only when
 * it is opened; every list is keyset paged). Both the platform editor and the objective picker use it: the parent says what
 * a topic and an objective row offer (`topicActions`, `renderObjective`), the tree knows nothing of editing or choosing.
 */
export function TopicTree({
  source,
  versionId,
  scope,
  names,
  topicActions,
  renderObjective,
  emptyText,
}: {
  source: BrowseSource;
  versionId: string;
  scope: { subjectId?: string; levelId?: string };
  names?: TreeNames;
  /** Buttons at the end of an opened topic (add an objective, edit, delete); they get the topic. */
  topicActions?: (topic: Topic) => React.ReactNode;
  renderObjective: (objective: Objective) => React.ReactNode;
  emptyText: string;
}) {
  const topics = useTopics(source, versionId, scope);
  const t = useTranslations("console.curriculum.tree");
  if (topics.query.isPending) return <LoadingRows rows={3} />;
  if (topics.query.isError) return <ErrorNotice message={errorMessage(topics.query.error, t("loadFailed"))} onRetry={() => void topics.query.refetch()} />;
  if (topics.items.length === 0) return <EmptyNotice>{emptyText}</EmptyNotice>;
  return (
    <div className="flex flex-col gap-2" data-testid="curriculum-tree">
      <ul className="flex flex-col gap-1.5">
        {topics.items.map((topic) => (
          <TopicNode key={topic.id} source={source} versionId={versionId} topic={topic} names={names} showWhere={!scope.subjectId || !scope.levelId} topicActions={topicActions} renderObjective={renderObjective} />
        ))}
      </ul>
      <LoadMore hasMore={!!topics.query.hasNextPage} loading={topics.query.isFetchingNextPage} onClick={() => void topics.query.fetchNextPage()} />
    </div>
  );
}

function TopicNode({
  source,
  versionId,
  topic,
  names,
  showWhere,
  topicActions,
  renderObjective,
}: {
  source: BrowseSource;
  versionId: string;
  topic: Topic;
  names?: TreeNames;
  showWhere: boolean;
  topicActions?: (topic: Topic) => React.ReactNode;
  renderObjective: (objective: Objective) => React.ReactNode;
}) {
  const t = useTranslations("console.curriculum.tree");
  const locale = useLocale();
  const [open, setOpen] = useState(false);
  const children = useTopics(source, versionId, { parentTopicId: topic.id }, open && topic.hasChildren);
  const objectives = useObjectives(source, versionId, topic.id, open && topic.objectiveCount > 0);
  const title = pickText(topic.title, locale);
  const actions = open ? topicActions?.(topic) : null;
  const where = showWhere && names ? [names.subject(topic.subjectId), names.level(topic.levelId)].filter(Boolean).join(" · ") : "";

  return (
    <li className="rounded-2xl border bg-card" data-testid="curriculum-topic">
      <button
        type="button"
        aria-expanded={open}
        onClick={() => setOpen(!open)}
        className="flex min-h-11 w-full items-center gap-2 rounded-2xl px-3 py-2 text-start hover:bg-accent/40 focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2 focus-visible:ring-offset-background focus-visible:outline-none"
      >
        <ChevronRightIcon aria-hidden className={cn("size-4 shrink-0 transition-transform motion-reduce:transition-none rtl:rotate-180", open && "rotate-90 rtl:rotate-90")} />
        <span className="min-w-0 flex-1">
          <span className="block font-semibold">
            {topic.code ? <span className="me-2 font-mono text-xs">{topic.code}</span> : null}
            {title}
          </span>
          {where ? <span className="block text-xs text-muted-foreground">{where}</span> : null}
        </span>
        <span className="text-xs whitespace-nowrap text-muted-foreground">{t("objectiveCount", { count: topic.objectiveCount })}</span>
      </button>
      {open ? (
        <div className="flex flex-col gap-2 border-t p-3 ps-8">
          {topic.hasChildren ? (
            children.query.isPending ? (
              <LoadingRows rows={2} />
            ) : children.query.isError ? (
              <ErrorNotice message={errorMessage(children.query.error, t("loadFailed"))} onRetry={() => void children.query.refetch()} />
            ) : (
              <>
                <ul className="flex flex-col gap-1.5">
                  {children.items.map((child) => (
                    <TopicNode key={child.id} source={source} versionId={versionId} topic={child} names={names} showWhere={false} topicActions={topicActions} renderObjective={renderObjective} />
                  ))}
                </ul>
                <LoadMore hasMore={!!children.query.hasNextPage} loading={children.query.isFetchingNextPage} onClick={() => void children.query.fetchNextPage()} />
              </>
            )
          ) : null}
          {topic.objectiveCount > 0 ? (
            objectives.query.isPending ? (
              <LoadingRows rows={2} />
            ) : objectives.query.isError ? (
              <ErrorNotice message={errorMessage(objectives.query.error, t("loadFailed"))} onRetry={() => void objectives.query.refetch()} />
            ) : (
              <>
                <ul className="flex flex-col gap-1.5">
                  {objectives.items.map((objective) => (
                    <li key={objective.id}>{renderObjective(objective)}</li>
                  ))}
                </ul>
                <LoadMore hasMore={!!objectives.query.hasNextPage} loading={objectives.query.isFetchingNextPage} onClick={() => void objectives.query.fetchNextPage()} />
              </>
            )
          ) : !topic.hasChildren ? (
            <p role="status" className="text-sm text-muted-foreground">
              {t("topicEmpty")}
            </p>
          ) : null}
          {actions ? <div className="flex flex-wrap gap-2">{actions}</div> : null}
        </div>
      ) : null}
    </li>
  );
}
