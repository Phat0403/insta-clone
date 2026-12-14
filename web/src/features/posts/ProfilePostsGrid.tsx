// Grid ported from vibeX src/pages/Profile.tsx (MIT, see THIRD_PARTY_NOTICES.md).
import { AlertCircle, Camera, Copy, Loader2 } from "lucide-react";
import { Link } from "react-router-dom";
import { useLoadMoreOnScroll } from "@/lib/useLoadMoreOnScroll";
import { BlurhashCanvas } from "@/media/PostImage";
import { useProfilePosts, type PostGridPage } from "./postsApi";

function tileLabel(item: PostGridPage["items"][number]): string {
  if (item.status === "PROCESSING") {
    return "Post, processing";
  }
  if (item.status === "FAILED") {
    return "Post, failed to publish";
  }
  return item.mediaCount > 1 ? `Post with ${item.mediaCount} photos` : "Post";
}

/** Three square thumbnails per row, newest first, loading more on scroll. */
export function ProfilePostsGrid({ username }: { username: string }) {
  const posts = useProfilePosts(username);
  const sentinel = useLoadMoreOnScroll<HTMLDivElement>(posts);

  if (posts.isPending) {
    return null;
  }
  if (posts.isError) {
    return (
      <p className="py-12 text-center text-sm text-muted-foreground">Couldn&apos;t load posts.</p>
    );
  }

  const items = posts.data.pages.flatMap((page) => page.items);
  if (items.length === 0) {
    return (
      <div className="flex flex-col items-center py-12 text-muted-foreground">
        <Camera className="mb-3 h-10 w-10" />
        <p className="text-sm">No posts yet</p>
      </div>
    );
  }
  return (
    <>
      <ul className="grid grid-cols-3 gap-1 md:gap-4" aria-label="Posts">
        {items.map((item) => (
          <li key={item.id}>
            <Link
              to={`/p/${item.id}`}
              aria-label={tileLabel(item)}
              className="group relative block aspect-square overflow-hidden bg-muted"
            >
              {item.status === "PUBLISHED" && item.blurhash && (
                <BlurhashCanvas hash={item.blurhash} className="absolute inset-0 h-full w-full" />
              )}
              {item.status === "PUBLISHED" && item.thumbnailUrl && (
                <img
                  src={item.thumbnailUrl}
                  alt=""
                  loading="lazy"
                  decoding="async"
                  className="relative h-full w-full object-cover transition-transform group-hover:scale-105"
                />
              )}
              {item.status === "PROCESSING" && (
                <span className="flex h-full items-center justify-center text-muted-foreground">
                  <Loader2 className="h-6 w-6 animate-spin" aria-hidden="true" />
                </span>
              )}
              {item.status === "FAILED" && (
                <span className="flex h-full items-center justify-center text-destructive">
                  <AlertCircle className="h-6 w-6" aria-hidden="true" />
                </span>
              )}
              {item.mediaCount > 1 && (
                <Copy className="absolute right-2 top-2 h-5 w-5 text-white drop-shadow" />
              )}
            </Link>
          </li>
        ))}
      </ul>
      <div ref={sentinel} data-testid="load-more" className="h-8" />
      {posts.isFetchingNextPage && (
        <p className="text-center text-sm text-muted-foreground">Loading…</p>
      )}
    </>
  );
}
