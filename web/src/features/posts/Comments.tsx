// Comment rows ported from vibeX src/pages/PostDetail.tsx (MIT, see THIRD_PARTY_NOTICES.md).
import { Loader2, PlusCircle, Smile, Trash2 } from "lucide-react";
import { useId, useState, type FormEvent, type Ref } from "react";
import { Link } from "react-router-dom";
import { ApiError } from "@/api/client";
import { useAuth } from "@/auth/useAuth";
import { InertButton } from "@/components/InertButton";
import { UserAvatar } from "@/components/UserAvatar";
import { codePointLength } from "@/features/profile/profileApi";
import { timeAgo } from "@/lib/timeAgo";
import { cn } from "@/lib/utils";
import {
  MAX_COMMENT,
  useAddComment,
  useComments,
  useDeleteComment,
  type Comment,
} from "./commentsApi";
import type { Post } from "./postsApi";

/** The post's comments, newest first. Text is plain text: React escapes it, line breaks are kept. */
export function CommentList({ post }: { post: Post }) {
  const comments = useComments(post.id);

  if (comments.isPending) {
    return null;
  }
  if (comments.isError) {
    return <p className="text-sm text-muted-foreground">Couldn&apos;t load comments.</p>;
  }
  const items = comments.data.pages.flatMap((page) => page.items);
  return (
    <>
      {items.length > 0 && (
        <ul className="space-y-4" aria-label="Comments">
          {items.map((comment) => (
            <CommentRow key={comment.id} comment={comment} post={post} />
          ))}
        </ul>
      )}
      {comments.hasNextPage && (
        <button
          type="button"
          aria-label="Load more comments"
          title="Load more comments"
          className="mx-auto mt-4 flex h-10 w-10 items-center justify-center rounded-full hover:opacity-50"
          disabled={comments.isFetchingNextPage}
          onClick={() => void comments.fetchNextPage()}
        >
          {comments.isFetchingNextPage ? (
            <Loader2 className="h-6 w-6 animate-spin text-muted-foreground" />
          ) : (
            <PlusCircle className="h-6 w-6" />
          )}
        </button>
      )}
    </>
  );
}

function CommentRow({ comment, post }: { comment: Comment; post: Post }) {
  const { state } = useAuth();
  const deleteComment = useDeleteComment(post.id);
  const viewerId = state.user?.id;
  // The server decides; this only hides a button that would get 403.
  const canDelete = viewerId === comment.author.id || viewerId === post.author.id;

  return (
    <li className="group flex gap-3">
      <Link to={`/${comment.author.username}`} className="shrink-0">
        <UserAvatar
          username={comment.author.username}
          url={comment.author.avatarUrl}
          className="h-8 w-8 text-xs"
        />
      </Link>
      <div className="min-w-0 flex-1">
        <p className="whitespace-pre-line break-words text-sm">
          <Link to={`/${comment.author.username}`} className="mr-1 font-semibold">
            {comment.author.username}
          </Link>
          {comment.text}
        </p>
        <div className="mt-1 flex h-4 items-center gap-3 text-xs text-muted-foreground">
          <time dateTime={comment.createdAt}>{timeAgo(comment.createdAt)}</time>
          {canDelete && (
            <button
              type="button"
              aria-label={`Delete comment by ${comment.author.username}`}
              title="Delete comment"
              disabled={deleteComment.isPending}
              onClick={() => deleteComment.mutate(comment.id)}
              className="hover:text-destructive focus-visible:opacity-100 md:opacity-0 md:group-hover:opacity-100"
            >
              <Trash2 className="h-3.5 w-3.5" />
            </button>
          )}
        </div>
        {deleteComment.isError && (
          <p className="text-xs text-destructive" role="alert">
            Couldn&apos;t delete this comment.
          </p>
        )}
      </div>
    </li>
  );
}

export function CommentForm({
  postId,
  textareaRef,
  className,
}: {
  postId: string;
  textareaRef?: Ref<HTMLTextAreaElement>;
  className?: string;
}) {
  const inputId = useId();
  const addComment = useAddComment(postId);
  const [text, setText] = useState("");
  const length = codePointLength(text.trim());
  const tooLong = length > MAX_COMMENT;

  async function onSubmit(event: FormEvent) {
    event.preventDefault();
    try {
      await addComment.mutateAsync(text);
      setText("");
    } catch {
      // Shown from the mutation state below.
    }
  }

  return (
    <form onSubmit={onSubmit} className={cn("border-t border-border px-4 py-1.5", className)}>
      <div className="flex items-center gap-3">
        <InertButton aria-label="Emoji" className="-ml-1 p-1 hover:opacity-50">
          <Smile className="h-6 w-6" />
        </InertButton>
        <label htmlFor={inputId} className="sr-only">
          Add a comment
        </label>
        <textarea
          ref={textareaRef}
          id={inputId}
          value={text}
          onChange={(event) => setText(event.target.value)}
          placeholder="Add a comment…"
          rows={1}
          className="max-h-20 min-h-9 flex-1 resize-none bg-transparent py-2 text-sm outline-none placeholder:text-muted-foreground"
        />
        <button
          type="submit"
          className="text-sm font-semibold text-primary hover:text-foreground disabled:opacity-30 disabled:hover:text-primary"
          disabled={length === 0 || tooLong || addComment.isPending}
        >
          Post
        </button>
      </div>
      {length > 0 && (
        <p
          className={cn(
            "text-right text-xs",
            tooLong ? "text-destructive" : "text-muted-foreground",
          )}
          data-testid="comment-counter"
        >
          {length}/{MAX_COMMENT}
        </p>
      )}
      {addComment.isError && (
        <p className="text-xs text-destructive" role="alert">
          {addComment.error instanceof ApiError
            ? addComment.error.message
            : "Couldn't post your comment. Try again."}
        </p>
      )}
    </form>
  );
}
