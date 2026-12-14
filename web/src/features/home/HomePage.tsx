// Feed layout ported from vibeX src/pages/Home.tsx (MIT, see THIRD_PARTY_NOTICES.md).
import { useInfiniteQuery, useQueryClient } from "@tanstack/react-query";
import { useEffect } from "react";
import { Link } from "react-router-dom";
import { ApiError, apiFetch, readJson } from "@/api/client";
import { FullPageSpinner } from "@/auth/RequireAuth";
import { useAuth } from "@/auth/useAuth";
import { Button } from "@/components/ui/button";
import { PostCard } from "@/features/posts/PostCard";
import { feedKey, type FeedPage } from "@/features/posts/postsApi";
import { processingPollInterval } from "@/features/posts/processing";
import { useLoadMoreOnScroll } from "@/lib/useLoadMoreOnScroll";

function useFeed() {
  return useInfiniteQuery({
    queryKey: feedKey,
    queryFn: async ({ pageParam }) => {
      const query = pageParam ? `?cursor=${encodeURIComponent(pageParam)}` : "";
      return readJson<FeedPage>(await apiFetch(`/api/v1/feed${query}`));
    },
    initialPageParam: null as string | null,
    getNextPageParam: (page) => page.nextCursor,
    // Your own new post is in your feed while it is processed: refresh until it is published.
    refetchInterval: (query) =>
      processingPollInterval(query.state.data?.pages.flatMap((page) => page.items) ?? []),
  });
}

/** `/`: posts from the people you follow and from you, newest first, loading more on scroll. */
export function HomePage() {
  const { state } = useAuth();
  const queryClient = useQueryClient();
  const feed = useFeed();
  const sentinel = useLoadMoreOnScroll<HTMLDivElement>(feed);
  const { isFetchNextPageError, error } = feed;

  // A cursor the server no longer accepts (400): start again from the newest posts.
  useEffect(() => {
    if (isFetchNextPageError && error instanceof ApiError && error.status === 400) {
      void queryClient.resetQueries({ queryKey: feedKey });
    }
  }, [isFetchNextPageError, error, queryClient]);

  if (feed.isPending) {
    return <FullPageSpinner />;
  }
  if (feed.isError && !feed.data) {
    return (
      <div className="py-16 text-center text-sm text-muted-foreground">
        <p>Couldn&apos;t load your feed.</p>
        <Button variant="link" onClick={() => void feed.refetch()}>
          Try again
        </Button>
      </div>
    );
  }

  const posts = feed.data.pages.flatMap((page) => page.items);
  if (posts.length === 0) {
    return (
      <section className="mx-auto max-w-xl py-12 text-center">
        <h2 className="text-xl font-semibold">Welcome, {state.user?.username}</h2>
        <p className="mt-2 text-sm text-muted-foreground">
          Your feed is empty. Follow people to see their posts here.
        </p>
        <Button asChild className="mt-6">
          <Link to="/create">Share your first photo</Link>
        </Button>
      </section>
    );
  }
  return (
    <section className="mx-auto max-w-[470px] space-y-6" aria-label="Feed">
      {posts.map((post) => (
        <PostCard key={post.id} post={post} />
      ))}
      <div ref={sentinel} data-testid="load-more" className="h-8" />
      {feed.isFetchingNextPage && (
        <p className="text-center text-sm text-muted-foreground">Loading…</p>
      )}
      {!feed.hasNextPage && (
        <p className="pb-6 text-center text-sm text-muted-foreground">You&apos;re all caught up</p>
      )}
    </section>
  );
}
