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

/** Instagram's tight grid of square thumbnails, newest first, loading more on scroll. */
export function ProfilePostsGrid({
  username,
  isOwnProfile = false,
}: {
  username: string;
  isOwnProfile?: boolean;
}) {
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
      <div className="flex flex-col items-center px-4 py-16 text-center">
        <span className="mb-4 flex h-[62px] w-[62px] items-center justify-center rounded-full border-2 border-foreground">
          <Camera className="h-8 w-8" strokeWidth={1.5} />
        </span>
        <h3 className="text-3xl font-extrabold">No posts yet</h3>
        {isOwnProfile && (
          <>
            <p className="mt-4 text-sm">When you share photos, they will appear on your profile.</p>
            <Link
              to="/create"
              className="mt-4 text-sm font-semibold text-primary hover:text-foreground"
            >
              Share your first photo
            </Link>
          </>
        )}
      </div>
    );
  }
  return (
    <>
      <ul className="grid grid-cols-3 gap-[2px] md:gap-1" aria-label="Posts">
        {items.map((item) => (
          <li key={item.id}>
            <Link
              to={`/p/${item.id}`}
              aria-label={tileLabel(item)}
              className="group relative block aspect-square overflow-hidden bg-secondary"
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
                  className="relative h-full w-full object-cover"
                />
              )}
              <span className="absolute inset-0 bg-black/30 opacity-0 transition-opacity group-hover:opacity-100 group-focus-visible:opacity-100" />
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
                <Copy
                  className="absolute right-2 top-2 h-5 w-5 -scale-x-100 text-white drop-shadow-[0_0_3px_rgba(0,0,0,0.8)]"
                  strokeWidth={2.5}
                />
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
