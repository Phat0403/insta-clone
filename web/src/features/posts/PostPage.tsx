// Layout ported from vibeX src/pages/PostDetail.tsx (MIT, see THIRD_PARTY_NOTICES.md).
import { ChevronLeft, ChevronRight, Trash2 } from "lucide-react";
import { useState } from "react";
import { Link, useNavigate, useParams } from "react-router-dom";
import { ApiError } from "@/api/client";
import { FullPageSpinner } from "@/auth/RequireAuth";
import { useAuth } from "@/auth/useAuth";
import { UserAvatar } from "@/components/UserAvatar";
import { Button } from "@/components/ui/button";
import { Card } from "@/components/ui/card";
import { cn } from "@/lib/utils";
import { CommentForm, CommentList } from "./Comments";
import { LikeButton } from "./LikeButton";
import { useDeletePost, usePost, type Post } from "./postsApi";

/** `/p/:postId`: the carousel, author, caption, and delete for the author. */
export function PostPage() {
  const { postId = "" } = useParams();
  const { data: post, error, isPending } = usePost(postId);

  if (isPending) {
    return <FullPageSpinner />;
  }
  if (error) {
    return error instanceof ApiError && error.status === 404 ? (
      <section className="mx-auto max-w-xl py-16 text-center">
        <h1 className="text-xl font-semibold">Sorry, this post isn&apos;t available.</h1>
        <p className="mt-3 text-sm text-muted-foreground">
          It may have been deleted.{" "}
          <Link to="/" className="text-primary">
            Go back home.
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

function PostDetail({ post }: { post: Post }) {
  const { state } = useAuth();
  const { author } = post;
  const isAuthor = state.user?.id === author.id;

  return (
    <div className="mx-auto max-w-4xl">
      <Card className="overflow-hidden">
        <div className="grid md:grid-cols-2">
          <Carousel post={post} />
          <div className="flex flex-col">
            <div className="flex items-center gap-3 border-b p-4">
              <Link to={`/${author.username}`} className="flex min-w-0 flex-1 items-center gap-3">
                <UserAvatar
                  username={author.username}
                  url={author.avatarUrl}
                  className="h-8 w-8 text-sm"
                />
                <span className="truncate text-sm font-semibold">{author.username}</span>
              </Link>
            </div>
            <div className="max-h-[420px] flex-1 space-y-4 overflow-y-auto p-4">
              {post.caption && (
                <p className="whitespace-pre-line break-words text-sm" data-testid="caption">
                  <Link to={`/${author.username}`} className="mr-1 font-semibold">
                    {author.username}
                  </Link>
                  {post.caption}
                </p>
              )}
              <CommentList post={post} />
            </div>
            <div className="space-y-1 border-t p-4">
              <LikeButton post={post} />
              <p className="text-sm text-muted-foreground" data-testid="comment-count">
                {post.commentCount.toLocaleString("en-US")}{" "}
                {post.commentCount === 1 ? "comment" : "comments"}
              </p>
              <time dateTime={post.createdAt} className="block text-xs text-muted-foreground">
                {new Date(post.createdAt).toLocaleDateString("en-US", {
                  year: "numeric",
                  month: "long",
                  day: "numeric",
                })}
              </time>
            </div>
            <CommentForm postId={post.id} />
            {isAuthor && <DeletePost post={post} />}
          </div>
        </div>
      </Card>
    </div>
  );
}

function Carousel({ post }: { post: Post }) {
  const [index, setIndex] = useState(0);
  const count = post.media.length;
  const current = post.media[index]!;

  return (
    <div className="relative aspect-square bg-muted" aria-roledescription="carousel">
      <img
        src={current.url}
        alt={`Photo ${index + 1} of ${count} by ${post.author.username}`}
        className="h-full w-full object-cover"
      />
      {count > 1 && (
        <>
          {index > 0 && (
            <CarouselArrow label="Previous photo" side="left" onClick={() => setIndex(index - 1)}>
              <ChevronLeft className="h-5 w-5" />
            </CarouselArrow>
          )}
          {index < count - 1 && (
            <CarouselArrow label="Next photo" side="right" onClick={() => setIndex(index + 1)}>
              <ChevronRight className="h-5 w-5" />
            </CarouselArrow>
          )}
          <div className="absolute inset-x-0 bottom-3 flex justify-center gap-1">
            {post.media.map((media, dot) => (
              <button
                key={media.id}
                type="button"
                aria-label={`Show photo ${dot + 1}`}
                aria-current={dot === index}
                onClick={() => setIndex(dot)}
                className={cn(
                  "h-1.5 w-1.5 rounded-full",
                  dot === index ? "bg-white" : "bg-white/50",
                )}
              />
            ))}
          </div>
        </>
      )}
    </div>
  );
}

function CarouselArrow({
  label,
  side,
  onClick,
  children,
}: {
  label: string;
  side: "left" | "right";
  onClick: () => void;
  children: React.ReactNode;
}) {
  return (
    <button
      type="button"
      aria-label={label}
      onClick={onClick}
      className={cn(
        "absolute top-1/2 flex h-8 w-8 -translate-y-1/2 items-center justify-center rounded-full bg-white/80 text-black shadow hover:bg-white",
        side === "left" ? "left-3" : "right-3",
      )}
    >
      {children}
    </button>
  );
}

function DeletePost({ post }: { post: Post }) {
  const navigate = useNavigate();
  const deletePost = useDeletePost(post.id);
  const [confirming, setConfirming] = useState(false);

  async function onDelete() {
    try {
      await deletePost.mutateAsync();
      navigate(`/${post.author.username}`, { replace: true });
    } catch {
      // The error is shown from the mutation state below.
    }
  }

  return (
    <div className="border-t p-4">
      {confirming ? (
        <div role="alertdialog" aria-labelledby="delete-post-title" className="space-y-3">
          <p id="delete-post-title" className="text-sm font-semibold">
            Delete this post? This can&apos;t be undone.
          </p>
          <div className="flex gap-2">
            <Button
              variant="destructive"
              size="sm"
              onClick={onDelete}
              disabled={deletePost.isPending}
            >
              Delete
            </Button>
            <Button variant="secondary" size="sm" onClick={() => setConfirming(false)}>
              Cancel
            </Button>
          </div>
          {deletePost.isError && (
            <p className="text-xs text-destructive" role="alert">
              Couldn&apos;t delete this post. Try again.
            </p>
          )}
        </div>
      ) : (
        <Button
          variant="ghost"
          size="sm"
          className="gap-2 text-destructive"
          onClick={() => setConfirming(true)}
        >
          <Trash2 className="h-4 w-4" />
          Delete post
        </Button>
      )}
    </div>
  );
}
