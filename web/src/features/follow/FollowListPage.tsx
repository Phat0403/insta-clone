import { useEffect, useRef } from "react";
import { Link, useParams } from "react-router-dom";
import { FullPageSpinner } from "@/auth/RequireAuth";
import { useAuth } from "@/auth/useAuth";
import { RowFollowButton } from "./FollowButton";
import { useFollowList, type FollowListKind } from "./followApi";

const TITLES: Record<FollowListKind, string> = { followers: "Followers", following: "Following" };

/** `/:username/followers` and `/:username/following`, loading the next page when the bottom scrolls into view. */
export function FollowListPage({ kind }: { kind: FollowListKind }) {
  const { username = "" } = useParams();
  const { state } = useAuth();
  const list = useFollowList(username, kind);
  const sentinel = useRef<HTMLDivElement>(null);
  const { hasNextPage, isFetchingNextPage, fetchNextPage } = list;

  useEffect(() => {
    const element = sentinel.current;
    if (!element || !hasNextPage) {
      return;
    }
    const observer = new IntersectionObserver((entries) => {
      if (entries.some((entry) => entry.isIntersecting) && !isFetchingNextPage) {
        void fetchNextPage();
      }
    });
    observer.observe(element);
    return () => observer.disconnect();
  }, [hasNextPage, isFetchingNextPage, fetchNextPage]);

  if (list.isPending) {
    return <FullPageSpinner />;
  }
  if (list.isError) {
    return (
      <p className="py-16 text-center text-sm text-muted-foreground">
        Couldn&apos;t load this list.
      </p>
    );
  }

  const users = list.data.pages.flatMap((page) => page.items);
  return (
    <section className="mx-auto max-w-md">
      <h1 className="mb-1 text-center text-lg font-semibold">{TITLES[kind]}</h1>
      <p className="mb-4 text-center text-sm text-muted-foreground">
        <Link to={`/${username}`}>@{username}</Link>
      </p>
      {users.length === 0 ? (
        <p className="py-12 text-center text-sm text-muted-foreground">
          {kind === "followers" ? "No followers yet." : "Not following anyone yet."}
        </p>
      ) : (
        <ul className="divide-y rounded-lg border">
          {users.map((user) => (
            <li key={user.id} className="flex items-center justify-between gap-3 p-3">
              <Link to={`/${user.username}`} className="flex min-w-0 items-center gap-3">
                <span
                  aria-hidden="true"
                  className="flex h-10 w-10 shrink-0 items-center justify-center rounded-full bg-brand font-semibold text-white"
                >
                  {user.username[0]?.toUpperCase()}
                </span>
                <span className="min-w-0">
                  <span className="block truncate text-sm font-semibold">{user.username}</span>
                  {user.displayName && (
                    <span className="block truncate text-sm text-muted-foreground">
                      {user.displayName}
                    </span>
                  )}
                </span>
              </Link>
              {user.username !== state.user?.username && (
                <RowFollowButton username={user.username} initiallyFollowing={user.followedByMe} />
              )}
            </li>
          ))}
        </ul>
      )}
      <div ref={sentinel} data-testid="load-more" className="h-8" />
      {isFetchingNextPage && <p className="text-center text-sm text-muted-foreground">Loading…</p>}
    </section>
  );
}
