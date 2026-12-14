// Comment rows ported from vibeX src/pages/PostDetail.tsx (MIT, see THIRD_PARTY_NOTICES.md).
import { Trash2 } from "lucide-react";
import { useId, useState, type FormEvent } from "react";
import { Link } from "react-router-dom";
import { ApiError } from "@/api/client";
import { useAuth } from "@/auth/useAuth";
import { UserAvatar } from "@/components/UserAvatar";
import { Button } from "@/components/ui/button";
import { codePointLength } from "@/features/profile/profileApi";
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
        <ul className="space-y-3" aria-label="Comments">
          {items.map((comment) => (
            <CommentRow key={comment.id} comment={comment} post={post} />
          ))}
        </ul>
      )}
      {comments.hasNextPage && (
        <Button
          variant="ghost"
          size="sm"
          className="text-muted-foreground"
          disabled={comments.isFetchingNextPage}
          onClick={() => void comments.fetchNextPage()}
        >
          {comments.isFetchingNextPage ? "Loading…" : "Load more comments"}
        </Button>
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
        <time dateTime={comment.createdAt} className="text-xs text-muted-foreground">
          {new Date(comment.createdAt).toLocaleDateString("en-US", {
            month: "short",
            day: "numeric",
          })}
        </time>
        {deleteComment.isError && (
          <p className="text-xs text-destructive" role="alert">
            Couldn&apos;t delete this comment.
          </p>
        )}
      </div>
      {canDelete && (
        <button
          type="button"
          aria-label={`Delete comment by ${comment.author.username}`}
          disabled={deleteComment.isPending}
          onClick={() => deleteComment.mutate(comment.id)}
          className="h-8 w-8 shrink-0 rounded-full text-muted-foreground opacity-60 hover:text-destructive hover:opacity-100 group-hover:opacity-100"
        >
          <Trash2 className="mx-auto h-4 w-4" />
        </button>
      )}
    </li>
  );
}

export function CommentForm({ postId }: { postId: string }) {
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
    <form onSubmit={onSubmit} className="border-t p-4">
      <div className="flex items-end gap-2">
        <label htmlFor={inputId} className="sr-only">
          Add a comment
        </label>
        <textarea
          id={inputId}
          value={text}
          onChange={(event) => setText(event.target.value)}
          placeholder="Add a comment…"
          rows={1}
          className="max-h-24 min-h-9 flex-1 resize-none bg-transparent py-2 text-sm outline-none placeholder:text-muted-foreground"
        />
        <Button
          type="submit"
          variant="ghost"
          size="sm"
          className="font-semibold text-primary"
          disabled={length === 0 || tooLong || addComment.isPending}
        >
          Post
        </Button>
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
