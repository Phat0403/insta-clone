// Card and carousel ported from vibeX src/components/PostCard.tsx and src/pages/PostDetail.tsx
// (MIT, see THIRD_PARTY_NOTICES.md).
import {
  Bookmark,
  ChevronLeft,
  ChevronRight,
  Heart,
  MessageCircle,
  MoreHorizontal,
} from "lucide-react";
import { useEffect, useRef, useState, type MouseEvent, type ReactNode } from "react";
import { Link } from "react-router-dom";
import { InertButton } from "@/components/InertButton";
import { UserAvatar } from "@/components/UserAvatar";
import { SharePostButton } from "@/features/messages/SharePost";
import { timeAgo } from "@/lib/timeAgo";
import { cn } from "@/lib/utils";
import { carouselAspectRatio } from "@/media/imageSizing";
import { PostImage } from "@/media/PostImage";
import { LikeButton, LikeCount, LikeError } from "./LikeButton";
import { PostStatusPanel } from "./PostStatus";
import type { Post } from "./postsApi";
import { useLike } from "./useLike";

/** Ringed avatar and username, linking to the author's profile. */
export function PostAuthorHeader({ post }: { post: Post }) {
  const { author } = post;
  return (
    <Link to={`/${author.username}`} className="flex min-w-0 items-center gap-3">
      <UserAvatar
        username={author.username}
        url={author.avatarUrl}
        className="h-8 w-8 text-sm"
        ring
      />
      <span className="truncate text-sm font-semibold">{author.username}</span>
    </Link>
  );
}

/** Instagram's actions row icon size and hit area. */
export const ACTION_ICON = "h-6 w-6";
export const ACTION_BUTTON = "p-2 hover:opacity-50";

/** Share (sends the post in a message) and Save (inert until saving exists). */
export function ShareAndSaveActions({ post }: { post: Post }) {
  return (
    <>
      <SharePostButton postId={post.id} className={ACTION_BUTTON} iconClassName={ACTION_ICON} />
      <span className="flex-1" />
      <InertButton aria-label="Save" className={ACTION_BUTTON}>
        <Bookmark className={ACTION_ICON} />
      </InertButton>
    </>
  );
}

/** A post in the feed: header, photos, actions, likes, caption, link to the comments. */
export function PostCard({ post }: { post: Post }) {
  const { setLiked, likeFromDoubleTap } = useLike(post);
  const postUrl = `/p/${post.id}`;

  return (
    <article
      aria-label={`Post by ${post.author.username}`}
      className="border-b border-border pb-4 md:pb-5"
    >
      <div className="flex items-center gap-1 px-3 py-2 md:px-0 md:pb-3 md:pt-0">
        <PostAuthorHeader post={post} />
        <span className="text-sm text-muted-foreground" aria-hidden="true">
          •
        </span>
        <Link to={postUrl} className="shrink-0 text-sm text-muted-foreground">
          <time dateTime={post.createdAt}>{timeAgo(post.createdAt)}</time>
        </Link>
        <span className="flex-1" />
        <InertButton aria-label="More options" className="-mr-2 p-2 hover:opacity-50">
          <MoreHorizontal className="h-6 w-6" />
        </InertButton>
      </div>
      {post.status === "PUBLISHED" ? (
        <Carousel
          post={post}
          onDoubleTap={likeFromDoubleTap}
          className="aspect-[4/5] md:overflow-hidden md:rounded md:border md:border-border"
        />
      ) : (
        <PostStatusPanel post={post} className="md:rounded md:border md:border-border" />
      )}
      <div className="px-3 md:px-0">
        <div className="-mx-2 flex items-center pt-1">
          <LikeButton post={post} setLiked={setLiked} />
          <Link to={postUrl} aria-label="Comment" className={ACTION_BUTTON}>
            <MessageCircle className={cn(ACTION_ICON, "-scale-x-100")} />
          </Link>
          <ShareAndSaveActions post={post} />
        </div>
        <LikeError setLiked={setLiked} />
        <LikeCount post={post} className="mt-1" />
        {post.caption && (
          <p className="mt-1 whitespace-pre-line break-words text-sm">
            <Link to={`/${post.author.username}`} className="mr-1 font-semibold">
              {post.author.username}
            </Link>
            {post.caption}
          </p>
        )}
        {post.commentCount > 0 && (
          <Link to={postUrl} className="mt-1 block text-sm text-muted-foreground">
            {post.commentCount === 1
              ? "View 1 comment"
              : `View all ${post.commentCount.toLocaleString("en-US")} comments`}
          </Link>
        )}
        <Link to={postUrl} className="mt-1 block text-sm text-muted-foreground">
          Add a comment…
        </Link>
      </div>
    </article>
  );
}

const HEART_MS = 900;

/**
 * The photos. The box takes the first photo's stored aspect ratio (within Instagram's limits)
 * before anything loads, so nothing shifts; `className` sets the ratio for older images without
 * stored sizes. With `onDoubleTap`, double-clicking (or double-tapping) a photo calls it and pops
 * a heart over the photo; the arrows and dots never count as a double tap.
 */
export function Carousel({
  post,
  className,
  onDoubleTap,
}: {
  post: Post;
  className?: string;
  onDoubleTap?: () => void;
}) {
  const [index, setIndex] = useState(0);
  // The shown heart's key: a new one per tap replays the animation on repeated double taps.
  const [heart, setHeart] = useState<number | null>(null);
  const taps = useRef(0);
  const heartTimer = useRef<ReturnType<typeof setTimeout>>(undefined);
  const count = post.media.length;
  const current = post.media[index]!;
  const aspectRatio = carouselAspectRatio(post.media);

  useEffect(() => () => clearTimeout(heartTimer.current), []);

  function onDoubleClick() {
    if (!onDoubleTap) {
      return;
    }
    onDoubleTap();
    setHeart(++taps.current);
    clearTimeout(heartTimer.current);
    heartTimer.current = setTimeout(() => setHeart(null), HEART_MS);
  }

  return (
    <div
      className={cn("relative aspect-square touch-manipulation select-none bg-muted", className)}
      style={aspectRatio ? { aspectRatio } : undefined}
      aria-roledescription="carousel"
      onDoubleClick={onDoubleClick}
    >
      <PostImage
        key={current.id}
        media={current}
        alt={`Photo ${index + 1} of ${count} by ${post.author.username}`}
      />
      {heart !== null && (
        <span
          key={heart}
          aria-hidden="true"
          data-testid="like-heart"
          className="pointer-events-none absolute inset-0 flex items-center justify-center"
        >
          <Heart className="h-24 w-24 animate-heart-pop fill-white text-white drop-shadow-[0_0_12px_rgba(0,0,0,0.35)] motion-reduce:animate-none" />
        </span>
      )}
      {count > 1 && (
        <>
          {index > 0 && (
            <CarouselArrow label="Previous photo" side="left" onClick={() => setIndex(index - 1)}>
              <ChevronLeft className="h-4 w-4" strokeWidth={3} />
            </CarouselArrow>
          )}
          {index < count - 1 && (
            <CarouselArrow label="Next photo" side="right" onClick={() => setIndex(index + 1)}>
              <ChevronRight className="h-4 w-4" strokeWidth={3} />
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
                onDoubleClick={stopDoubleTap}
                className={cn(
                  "h-1.5 w-1.5 rounded-full shadow",
                  dot === index ? "bg-white" : "bg-white/40",
                )}
              />
            ))}
          </div>
        </>
      )}
    </div>
  );
}

function stopDoubleTap(event: MouseEvent) {
  event.stopPropagation();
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
  children: ReactNode;
}) {
  return (
    <button
      type="button"
      aria-label={label}
      onClick={onClick}
      onDoubleClick={stopDoubleTap}
      className={cn(
        "absolute top-1/2 flex h-7 w-7 -translate-y-1/2 items-center justify-center rounded-full bg-white/80 text-black shadow hover:bg-white",
        side === "left" ? "left-3" : "right-3",
      )}
    >
      {children}
    </button>
  );
}
