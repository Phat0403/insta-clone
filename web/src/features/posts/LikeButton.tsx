import { Heart } from "lucide-react";
import { cn } from "@/lib/utils";
import { useSetLiked } from "./likeApi";
import type { Post } from "./postsApi";

export function LikeButton({ post }: { post: Post }) {
  const setLiked = useSetLiked(post.id);

  return (
    <div className="space-y-1">
      <button
        type="button"
        aria-label="Like"
        aria-pressed={post.likedByMe}
        onClick={() => setLiked.mutate(!post.likedByMe)}
        className="-ml-1 rounded-full p-1 transition-transform hover:opacity-70 active:scale-90"
      >
        <Heart className={cn("h-6 w-6", post.likedByMe && "fill-[#ff3040] text-[#ff3040]")} />
      </button>
      <p className="text-sm font-semibold" data-testid="like-count">
        {post.likeCount.toLocaleString("en-US")} {post.likeCount === 1 ? "like" : "likes"}
      </p>
      {setLiked.isError && (
        <p className="text-xs text-destructive" role="alert">
          Couldn&apos;t update your like. Try again.
        </p>
      )}
    </div>
  );
}
