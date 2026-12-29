"use client";

import { useInfiniteQuery, useMutation, useQueryClient } from "@tanstack/react-query";
import { EyeOffIcon, FlagIcon, Trash2Icon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useEffect, useMemo, useRef, useState } from "react";
import { toast } from "sonner";
import { EmptyNotice, ErrorNotice, LoadMore, LoadingRows } from "@/components/console/states";
import { useSubmit } from "@/components/console/use-submit";
import { ReportDialog } from "@/components/moderation/report-dialog";
import { Button } from "@/components/ui/button";
import { Textarea } from "@/components/ui/textarea";
import { errorMessage } from "@/lib/console/errors";
import { addComment, deleteComment, fetchComments, fk, setCommentHidden, translateComment, type FeedComment, type Post } from "@/lib/feed/queries";
import { mergePages, nextCursorOf } from "@/lib/feed/pages";
import { AuthorAvatar, AuthorName } from "./author";
import { RelativeTime } from "./relative-time";
import { TranslatableText } from "@/components/translation/translatable-text";
import { fromTextView } from "@/lib/translation/logic";

export const MAX_COMMENT = 1000;

/** The newest comments a post shows before its comments are opened. */
export const PREVIEW_COMMENTS = 2;

function useCommentPages(post: Post, enabled: boolean) {
  return useInfiniteQuery({
    queryKey: fk.comments(post.schoolId, post.id),
    queryFn: ({ pageParam }) => fetchComments(post.schoolId, post.id, pageParam),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => nextCursorOf(last),
    enabled,
  });
}

/**
 * The newest two comments under a post, only from what is already in memory: it never asks the API (a request per post
 * would be one per card of the feed). Comments come oldest first, so without the last page there is nothing to show, and
 * a list that has changed since it was read (invalidated) is not shown either.
 */
export function CommentPreview({ post }: { post: Post }) {
  const queryClient = useQueryClient();
  const list = useCommentPages(post, false);
  const stale = queryClient.getQueryState(fk.comments(post.schoolId, post.id))?.isInvalidated === true;
  if (!list.data || list.hasNextPage || stale) return null;
  const newest = mergePages(list.data.pages)
    .filter((comment) => comment.status === "VISIBLE" && comment.body)
    .slice(-PREVIEW_COMMENTS);
  if (newest.length === 0) return null;
  return (
    <ul className="flex flex-col gap-2" data-testid="comment-preview">
      {newest.map((comment) => (
        <li key={comment.id} className="flex items-start gap-2">
          <AuthorAvatar author={comment.author} size={28} />
          <div className="min-w-0 flex-1">
            <CommentByline comment={comment} />
            <p className="line-clamp-2 text-sm break-words whitespace-pre-wrap">{comment.body}</p>
          </div>
        </li>
      ))}
    </ul>
  );
}

function CommentByline({ comment, children }: { comment: FeedComment; children?: React.ReactNode }) {
  return (
    <div className="flex flex-wrap items-baseline gap-x-2 text-sm">
      <AuthorName author={comment.author} className="font-semibold" />
      <RelativeTime instant={comment.createdAt} className="text-xs text-muted-foreground" />
      {children}
    </div>
  );
}

/** The comments of a post: loaded when opened, announced politely when new ones arrive, and a box to add one. */
export function Comments({ post, focusForm = false }: { post: Post; focusForm?: boolean }) {
  const t = useTranslations("school.feed.comments");
  const queryClient = useQueryClient();
  const list = useCommentPages(post, true);
  const comments = useMemo(() => mergePages(list.data?.pages), [list.data]);
  const canWrite = !!post.rights.canComment && !!post.commentsEnabled;

  return (
    <section aria-label={t("title")} className="flex flex-col gap-3" data-testid="comments">
      {list.isPending ? (
        <LoadingRows rows={2} />
      ) : list.isError ? (
        <ErrorNotice message={errorMessage(list.error, t("loadFailed"))} onRetry={() => void list.refetch()} />
      ) : comments.length === 0 ? (
        <EmptyNotice>{post.commentsEnabled ? t("none") : t("off")}</EmptyNotice>
      ) : (
        <ul className="flex flex-col gap-3" aria-live="polite">
          {comments.map((comment) => (
            <CommentRow
              key={comment.id}
              comment={comment}
              post={post}
              onChanged={() => void queryClient.invalidateQueries({ queryKey: fk.all })}
            />
          ))}
        </ul>
      )}
      <LoadMore hasMore={!!list.hasNextPage} loading={list.isFetchingNextPage} onClick={() => void list.fetchNextPage()} />
      {canWrite ? <CommentForm post={post} autoFocus={focusForm} /> : post.commentsEnabled ? null : <p className="text-sm text-muted-foreground">{t("off")}</p>}
    </section>
  );
}

function CommentForm({ post, autoFocus }: { post: Post; autoFocus: boolean }) {
  const t = useTranslations("school.feed.comments");
  const [text, setText] = useState("");
  const input = useRef<HTMLTextAreaElement>(null);
  useEffect(() => {
    if (autoFocus) input.current?.focus();
  }, [autoFocus]);
  const send = useSubmit({
    mutationFn: (body: string, idempotencyKey: string) => addComment(post.schoolId, post.id, body, idempotencyKey),
    invalidate: [fk.all],
    errorFallback: t("sendFailed"),
    onSuccess: () => setText(""),
  });
  const trimmed = text.trim();
  return (
    <form
      className="flex flex-col gap-2"
      noValidate
      onSubmit={(event) => {
        event.preventDefault();
        if (trimmed && trimmed.length <= MAX_COMMENT) send.mutate(trimmed);
      }}
    >
      <label htmlFor={`comment-${post.id}`} className="text-sm font-medium">
        {t("label")}
      </label>
      <Textarea
        ref={input}
        id={`comment-${post.id}`}
        value={text}
        maxLength={MAX_COMMENT}
        rows={2}
        onChange={(event) => setText(event.target.value)}
        disabled={send.isPending}
        data-testid="comment-input"
      />
      <Button type="submit" size="sm" className="self-end" disabled={send.isPending || !trimmed} data-testid="comment-send">
        {t("send")}
      </Button>
    </form>
  );
}

function CommentRow({
  comment,
  post,
  onChanged,
}: {
  comment: FeedComment;
  post: Post;
  onChanged: () => void;
}) {
  const t = useTranslations("school.feed.comments");
  const [reporting, setReporting] = useState(false);
  const hidden = comment.status === "HIDDEN";
  // Anybody who sees somebody else's visible comment may report it; the API checks again and answers 404 for what the viewer cannot see.
  const canReport = !comment.mine && comment.status === "VISIBLE";

  const remove = useMutation({
    mutationFn: () => deleteComment(post.schoolId, post.id, comment.id),
    onSuccess: onChanged,
    onError: (error) => toast.error(errorMessage(error, t("actionFailed"))),
  });
  const hide = useMutation({
    mutationFn: () => setCommentHidden(post.schoolId, post.id, comment.id, !hidden),
    onSuccess: onChanged,
    onError: (error) => toast.error(errorMessage(error, t("actionFailed"))),
  });

  return (
    <li className="flex items-start gap-2" data-testid="comment">
      <AuthorAvatar author={comment.author} size={28} />
      <div className="flex min-w-0 flex-1 flex-col gap-1">
        <CommentByline comment={comment}>
          {hidden ? (
            <span className="inline-flex items-center gap-1 text-xs font-medium text-muted-foreground">
              <EyeOffIcon className="size-3" aria-hidden />
              {t("hidden")}
            </span>
          ) : null}
        </CommentByline>
        <TranslatableText
          area="feed"
          schoolId={post.schoolId}
          allowed={comment.status === "VISIBLE" && !!comment.body}
          itemKey={comment.id}
          sourceLanguage={comment.bodyLanguageCode}
          translate={async (language) => fromTextView(await translateComment(post.schoolId, post.id, comment.id, language))}
          text={comment.body ?? ""}
          render={(body, lang) => (
            <p className="break-words whitespace-pre-wrap" lang={lang}>
              {body}
            </p>
          )}
        />
        <div className="flex flex-wrap gap-1">
          {canReport ? (
            <Button type="button" variant="ghost" className="w-fit" size="sm" onClick={() => setReporting(true)} data-testid="comment-report">
              <FlagIcon aria-hidden />
              {t("report")}
            </Button>
          ) : null}
          {comment.canHide ? (
            <Button type="button" variant="ghost" size="sm" disabled={hide.isPending} onClick={() => hide.mutate()}>
              {hidden ? t("unhide") : t("hide")}
            </Button>
          ) : null}
          {comment.canDelete ? (
            <Button type="button" variant="ghost" size="sm" disabled={remove.isPending} onClick={() => remove.mutate()}>
              <Trash2Icon aria-hidden />
              {t("delete")}
            </Button>
          ) : null}
        </div>
        {reporting ? <ReportDialog target={{ type: "POST_COMMENT", id: comment.id }} onClose={() => setReporting(false)} /> : null}
      </div>
    </li>
  );
}
