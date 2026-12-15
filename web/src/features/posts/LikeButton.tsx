import { Heart } from "lucide-react";
import { cn } from "@/lib/utils";
import type { Post } from "./postsApi";
import type { SetLiked } from "./useLike";

/** The heart in a post's actions row: red and filled when liked. */
export function LikeButton({ post, setLiked }: { post: Post; setLiked: SetLiked }) {
  return (
    <button
      type="button"
      aria-label="Like"
      aria-pressed={post.likedByMe}
      onClick={() => setLiked.mutate(!post.likedByMe)}
      className="p-2 transition-transform hover:opacity-50 active:scale-90"
    >
      <Heart
        className={cn("h-6 w-6", post.likedByMe && "fill-[#ff3040] text-[#ff3040]")}
        strokeWidth={2}
      />
    </button>
  );
}

export function LikeCount({ post, className }: { post: Post; className?: string }) {
  return (
    <p className={cn("text-sm font-semibold", className)} data-testid="like-count">
      {post.likeCount.toLocaleString("en-US")} {post.likeCount === 1 ? "like" : "likes"}
    </p>
  );
}

export function LikeError({ setLiked, className }: { setLiked: SetLiked; className?: string }) {
  return setLiked.isError ? (
    <p className={cn("text-xs text-destructive", className)} role="alert">
      Couldn&apos;t update your like. Try again.
    </p>
  ) : null;
}
