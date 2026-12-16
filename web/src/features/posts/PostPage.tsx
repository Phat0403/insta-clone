// Layout ported from vibeX src/pages/PostDetail.tsx (MIT, see THIRD_PARTY_NOTICES.md).
import { MessageCircle, MoreHorizontal } from "lucide-react";
import { useEffect, useRef, useState } from "react";
import { Link, useNavigate, useParams } from "react-router-dom";
import { ApiError } from "@/api/client";
import { FullPageSpinner } from "@/auth/RequireAuth";
import { useAuth } from "@/auth/useAuth";
import { InertButton } from "@/components/InertButton";
import { UserAvatar } from "@/components/UserAvatar";
import { cn } from "@/lib/utils";
import { CommentForm, CommentList } from "./Comments";
import { LikeButton, LikeCount, LikeError } from "./LikeButton";
import {
  ACTION_BUTTON,
  ACTION_ICON,
  Carousel,
  PostAuthorHeader,
  ShareAndSaveActions,
} from "./PostCard";
import { PostMenu } from "./PostMenu";
import { PostStatusPanel } from "./PostStatus";
import { useDeletePost, usePost, type Post } from "./postsApi";
import { useLike } from "./useLike";

/** `/p/:postId`: the carousel, author, caption, comments, and delete for the author. */
export function PostPage() {
  const { postId = "" } = useParams();
  const { data: post, error, isPending } = usePost(postId);

  if (isPending) {
    return <FullPageSpinner />;
  }
  if (error) {
    return error instanceof ApiError && error.status === 404 ? (
      <section className="mx-auto max-w-xl px-4 py-16 text-center">
        <h1 className="text-2xl font-semibold">Sorry, this post isn&apos;t available.</h1>
        <p className="mt-6 text-base">
          The link you followed may be broken, or the post may have been removed.{" "}
          <Link to="/" className="text-[#00376b] dark:text-[#e0f1ff]">
            Go back to Instaclone.
          </Link>
        </p>
      </section>
    ) : (
      <p className="py-16 text-center text-sm text-muted-foreground">
        Couldn&apos;t load this post. Try again later.
      </p>
    );
  }
  return <PostDetail post={post} />;
}

/**
 * Instagram's desktop post: photos on the left, and on the right the header, the caption and
 * comments (scrolling), the actions, likes and date, then the comment box. On phones it is one
 * column: header, photos, actions, caption and comments, date, comment box. The right column's
 * pieces are ordered with flex `order` on phones, so each exists once in the DOM.
 */
function PostDetail({ post }: { post: Post }) {
  const { state } = useAuth();
  const navigate = useNavigate();
  const { author } = post;
  const isAuthor = state.user?.id === author.id;
  const { setLiked, likeFromDoubleTap } = useLike(post);
  const commentBox = useRef<HTMLTextAreaElement>(null);
  const [confirmingDelete, setConfirmingDelete] = useState(false);

  return (
    <div className="mx-auto max-w-[975px] md:px-5 md:py-6">
      <article
        aria-label={`Post by ${author.username}`}
        className="flex flex-col md:grid md:min-h-[450px] md:grid-cols-[minmax(0,1fr)_335px] md:border md:border-border lg:grid-cols-[minmax(0,1fr)_405px]"
      >
        <div className="order-1 flex items-center bg-black md:order-none md:border-r md:border-border">
          {post.status === "PUBLISHED" ? (
            <Carousel post={post} onDoubleTap={likeFromDoubleTap} className="w-full" />
          ) : (
            <PostStatusPanel
              post={post}
              className="w-full"
              onDeleted={() => navigate(`/${author.username}`, { replace: true })}
            />
          )}
        </div>
        <div className="contents md:relative md:block">
          <div className="contents md:absolute md:inset-0 md:flex md:flex-col">
            <div className="flex items-center gap-3 border-border px-3 py-2 md:border-b md:px-4 md:py-3.5">
              <PostAuthorHeader post={post} />
              <span className="flex-1" />
              {isAuthor ? (
                <PostMenu
                  items={[
                    {
                      label: "Delete post",
                      destructive: true,
                      onSelect: () => setConfirmingDelete(true),
                    },
                  ]}
                />
              ) : (
                <InertButton aria-label="More options" className="-mr-2 p-2 hover:opacity-50">
                  <MoreHorizontal className="h-6 w-6" />
                </InertButton>
              )}
            </div>
            <div className="order-3 space-y-4 px-3 pb-2 md:order-none md:min-h-0 md:flex-1 md:overflow-y-auto md:p-4">
              {post.caption && (
                <div className="flex gap-3">
                  <Link to={`/${author.username}`} className="hidden shrink-0 md:block">
                    <UserAvatar
                      username={author.username}
                      url={author.avatarUrl}
                      className="h-8 w-8 text-xs"
                    />
                  </Link>
                  <p
                    className="min-w-0 whitespace-pre-line break-words text-sm"
                    data-testid="caption"
                  >
                    <Link to={`/${author.username}`} className="mr-1 font-semibold">
                      {author.username}
                    </Link>
                    {post.caption}
                  </p>
                </div>
              )}
              <CommentList post={post} />
            </div>
            <div className="order-2 px-3 md:order-none md:border-t md:border-border md:px-4">
              <div className="-mx-2 flex items-center pt-1">
                <LikeButton post={post} setLiked={setLiked} />
                <button
                  type="button"
                  aria-label="Comment"
                  onClick={() => commentBox.current?.focus()}
                  className={ACTION_BUTTON}
                >
                  <MessageCircle className={cn(ACTION_ICON, "-scale-x-100")} />
                </button>
                <ShareAndSaveActions post={post} />
              </div>
              <LikeError setLiked={setLiked} />
              <LikeCount post={post} className="mb-2 mt-1" />
            </div>
            <div className="order-4 flex items-center gap-2 px-3 pb-3 text-xs text-muted-foreground md:order-none md:px-4">
              <time dateTime={post.createdAt} className="uppercase tracking-wide">
                {new Date(post.createdAt).toLocaleDateString("en-US", {
                  year: "numeric",
                  month: "long",
                  day: "numeric",
                })}
              </time>
              <span aria-hidden="true">•</span>
              <span data-testid="comment-count">
                {post.commentCount.toLocaleString("en-US")}{" "}
                {post.commentCount === 1 ? "comment" : "comments"}
              </span>
            </div>
            <CommentForm
              postId={post.id}
              textareaRef={commentBox}
              className="order-5 md:order-none"
            />
          </div>
        </div>
      </article>
      {confirmingDelete && (
        <DeletePostDialog post={post} onCancel={() => setConfirmingDelete(false)} />
      )}
    </div>
  );
}

/** Instagram's confirmation dialog over a dimmed page. Escape cancels. */
function DeletePostDialog({ post, onCancel }: { post: Post; onCancel: () => void }) {
  const navigate = useNavigate();
  const deletePost = useDeletePost(post.id);
  const cancel = useRef<HTMLButtonElement>(null);

  useEffect(() => cancel.current?.focus(), []);
  useEffect(() => {
    function onKeyDown(event: KeyboardEvent) {
      if (event.key === "Escape") {
        onCancel();
      }
    }
    document.addEventListener("keydown", onKeyDown);
    return () => document.removeEventListener("keydown", onKeyDown);
  }, [onCancel]);

  async function onDelete() {
    try {
      await deletePost.mutateAsync();
      navigate(`/${post.author.username}`, { replace: true });
    } catch {
      // The error is shown from the mutation state below.
    }
  }

  return (
    <div
      className="fixed inset-0 z-50 flex items-center justify-center bg-black/65 p-6 animate-fade-in"
      onClick={(event) => event.target === event.currentTarget && onCancel()}
    >
      <div
        role="alertdialog"
        aria-modal="true"
        aria-labelledby="delete-post-title"
        aria-describedby="delete-post-description"
        className="w-full max-w-[400px] overflow-hidden rounded-xl bg-popover text-center text-popover-foreground"
      >
        <div className="px-8 pb-4 pt-8">
          <p id="delete-post-title" className="text-xl">
            Delete this post?
          </p>
          <p id="delete-post-description" className="mt-1 text-sm text-muted-foreground">
            This can&apos;t be undone.
          </p>
          {deletePost.isError && (
            <p className="mt-2 text-xs text-destructive" role="alert">
              Couldn&apos;t delete this post. Try again.
            </p>
          )}
        </div>
        <button
          type="button"
          onClick={onDelete}
          disabled={deletePost.isPending}
          className="block min-h-12 w-full border-t border-border text-sm font-bold text-destructive disabled:opacity-50"
        >
          Delete
        </button>
        <button
          ref={cancel}
          type="button"
          onClick={onCancel}
          className="block min-h-12 w-full border-t border-border text-sm"
        >
          Cancel
        </button>
      </div>
    </div>
  );
}
