// Card and carousel ported from vibeX src/components/PostCard.tsx and src/pages/PostDetail.tsx
// (MIT, see THIRD_PARTY_NOTICES.md).
import { ChevronLeft, ChevronRight, MessageCircle } from "lucide-react";
import { useState } from "react";
import { Link } from "react-router-dom";
import { UserAvatar } from "@/components/UserAvatar";
import { Card } from "@/components/ui/card";
import { timeAgo } from "@/lib/timeAgo";
import { cn } from "@/lib/utils";
import { carouselAspectRatio } from "@/media/imageSizing";
import { PostImage } from "@/media/PostImage";
import { LikeButton } from "./LikeButton";
import { PostStatusPanel } from "./PostStatus";
import type { Post } from "./postsApi";

export function PostAuthorHeader({ post }: { post: Post }) {
  const { author } = post;
  return (
    <Link to={`/${author.username}`} className="flex min-w-0 flex-1 items-center gap-3">
      <UserAvatar username={author.username} url={author.avatarUrl} className="h-8 w-8 text-sm" />
      <span className="truncate text-sm font-semibold">{author.username}</span>
    </Link>
  );
}

/** A post in the feed: header, photos, like, caption, link to the comments. */
export function PostCard({ post }: { post: Post }) {
  return (
    <Card className="overflow-hidden" aria-label={`Post by ${post.author.username}`} role="article">
      <div className="flex items-center gap-3 p-3">
        <PostAuthorHeader post={post} />
        <Link to={`/p/${post.id}`} className="shrink-0 text-xs text-muted-foreground">
          <time dateTime={post.createdAt}>{timeAgo(post.createdAt)}</time>
        </Link>
      </div>
      {post.status === "PUBLISHED" ? (
        <Carousel post={post} className="aspect-[4/5]" />
      ) : (
        <PostStatusPanel post={post} />
      )}
      <div className="space-y-2 p-3">
        <LikeButton post={post} />
        {post.caption && (
          <p className="whitespace-pre-line break-words text-sm">
            <Link to={`/${post.author.username}`} className="mr-1 font-semibold">
              {post.author.username}
            </Link>
            {post.caption}
          </p>
        )}
        <Link
          to={`/p/${post.id}`}
          className="flex items-center gap-1 text-sm text-muted-foreground hover:text-foreground"
        >
          <MessageCircle className="h-4 w-4" />
          {post.commentCount === 0
            ? "Add a comment"
            : `View ${post.commentCount === 1 ? "1 comment" : `all ${post.commentCount.toLocaleString("en-US")} comments`}`}
        </Link>
      </div>
    </Card>
  );
}

/**
 * The photos. The box takes the first photo's stored aspect ratio (within Instagram's limits)
 * before anything loads, so nothing shifts; `className` sets the ratio for older images without
 * stored sizes.
 */
export function Carousel({ post, className }: { post: Post; className?: string }) {
  const [index, setIndex] = useState(0);
  const count = post.media.length;
  const current = post.media[index]!;
  const aspectRatio = carouselAspectRatio(post.media);

  return (
    <div
      className={cn("relative aspect-square bg-muted", className)}
      style={aspectRatio ? { aspectRatio } : undefined}
      aria-roledescription="carousel"
    >
      <PostImage
        key={current.id}
        media={current}
        alt={`Photo ${index + 1} of ${count} by ${post.author.username}`}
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
