// Feed layout ported from vibeX src/pages/Home.tsx (MIT, see THIRD_PARTY_NOTICES.md).
import { useInfiniteQuery, useQueryClient } from "@tanstack/react-query";
import { Camera, Check } from "lucide-react";
import { useEffect, type ReactNode } from "react";
import { Link } from "react-router-dom";
import { ApiError, apiFetch, readJson } from "@/api/client";
import { FullPageSpinner } from "@/auth/RequireAuth";
import { useAuth } from "@/auth/useAuth";
import { Button } from "@/components/ui/button";
import { PostCard } from "@/features/posts/PostCard";
import { feedKey, type FeedPage } from "@/features/posts/postsApi";
import { processingPollInterval } from "@/features/posts/processing";
import { useProfile } from "@/features/profile/profileApi";
import { useLoadMoreOnScroll } from "@/lib/useLoadMoreOnScroll";
import { FeedSideColumn } from "./FeedSideColumn";
import { StoriesTray } from "./StoriesTray";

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

/**
 * `/`: the stories tray and posts from the people you follow and from you, newest first, loading
 * more on scroll; from 1280 px a side column with your account.
 */
export function HomePage() {
  const { state } = useAuth();
  // Signed in under RequireAuth.
  const username = state.user?.username ?? "";
  const viewer = useProfile(username).data;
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
  const avatarUrl = viewer?.avatarUrl;
  const layout = (feedColumn: ReactNode) => (
    <div className="flex justify-center gap-16">
      <div className="w-full max-w-[470px] min-w-0 md:pt-4">{feedColumn}</div>
      <FeedSideColumn username={username} displayName={viewer?.displayName} avatarUrl={avatarUrl} />
    </div>
  );

  if (feed.isError && !feed.data) {
    return layout(
      <div className="py-16 text-center text-sm text-muted-foreground">
        <p>Couldn&apos;t load your feed.</p>
        <Button variant="link" onClick={() => void feed.refetch()}>
          Try again
        </Button>
      </div>,
    );
  }

  const posts = feed.data.pages.flatMap((page) => page.items);
  const tray = <StoriesTray viewer={{ id: state.user?.id, username, avatarUrl }} posts={posts} />;
  if (posts.length === 0) {
    return layout(
      <>
        {tray}
        <section className="px-6 py-14 text-center">
          <span className="mx-auto flex h-24 w-24 items-center justify-center rounded-full border-2 border-foreground">
            <Camera className="h-12 w-12" strokeWidth={1.5} />
          </span>
          <h2 className="mt-5 text-3xl font-extrabold">Welcome, {username}</h2>
          <p className="mt-4 text-sm">Your feed is empty.</p>
          <p className="text-sm">Follow people to see their posts here.</p>
          <Button asChild className="mt-6">
            <Link to="/create">Share your first photo</Link>
          </Button>
        </section>
      </>,
    );
  }
  return layout(
    <>
      {tray}
      <section className="space-y-4 md:mt-4 md:space-y-5" aria-label="Feed">
        {posts.map((post) => (
          <PostCard key={post.id} post={post} />
        ))}
        <div ref={sentinel} data-testid="load-more" className="h-8" />
        {feed.isFetchingNextPage && (
          <p className="text-center text-sm text-muted-foreground">Loading…</p>
        )}
        {!feed.hasNextPage && (
          <div className="flex flex-col items-center gap-3 pb-12 pt-4 text-center">
            <span className="rounded-full bg-brand p-[2px]">
              <span className="flex h-20 w-20 items-center justify-center rounded-full bg-background">
                <Check className="h-10 w-10 text-[#d6249f]" strokeWidth={2.5} />
              </span>
            </span>
            <p className="text-xl">You&apos;re all caught up</p>
          </div>
        )}
      </section>
    </>,
  );
}
