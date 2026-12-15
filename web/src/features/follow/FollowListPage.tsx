import { ChevronLeft, Search } from "lucide-react";
import { Link, useParams } from "react-router-dom";
import { FullPageSpinner } from "@/auth/RequireAuth";
import { useAuth } from "@/auth/useAuth";
import { InertButton } from "@/components/InertButton";
import { UserAvatar } from "@/components/UserAvatar";
import { useLoadMoreOnScroll } from "@/lib/useLoadMoreOnScroll";
import { RowFollowButton } from "./FollowButton";
import { useFollowList, type FollowListKind } from "./followApi";

const TITLES: Record<FollowListKind, string> = { followers: "Followers", following: "Following" };

/** `/:username/followers` and `/:username/following`, loading the next page when the bottom scrolls into view. */
export function FollowListPage({ kind }: { kind: FollowListKind }) {
  const { username = "" } = useParams();
  const { state } = useAuth();
  const list = useFollowList(username, kind);
  const sentinel = useLoadMoreOnScroll<HTMLDivElement>(list);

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
    <section className="mx-auto max-w-[400px] md:mt-8 md:overflow-hidden md:rounded-xl md:border">
      <header className="grid h-[43px] grid-cols-[1fr_auto_1fr] items-center border-b px-2">
        <Link
          to={`/${username}`}
          className="flex min-w-0 items-center gap-0.5 text-sm text-muted-foreground hover:text-foreground"
        >
          <ChevronLeft className="h-5 w-5 shrink-0" />
          <span className="truncate">@{username}</span>
        </Link>
        <h1 className="text-base font-bold">{TITLES[kind]}</h1>
      </header>
      <div className="px-4 py-2">
        <InertButton className="flex h-9 w-full items-center gap-2 rounded-lg bg-secondary px-4 text-sm text-muted-foreground">
          <Search className="h-4 w-4" />
          Search
        </InertButton>
      </div>
      {users.length === 0 ? (
        <p className="py-12 text-center text-sm text-muted-foreground">
          {kind === "followers" ? "No followers yet." : "Not following anyone yet."}
        </p>
      ) : (
        <ul aria-label={TITLES[kind]} className="pb-2">
          {users.map((user) => (
            <li key={user.id} className="flex items-center justify-between gap-3 px-4 py-2">
              <Link to={`/${user.username}`} className="flex min-w-0 items-center gap-3">
                {/* The list API has no avatar URL, so every row shows the initial. */}
                <UserAvatar username={user.username} url={null} className="h-11 w-11 text-lg" />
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
      <div ref={sentinel} data-testid="load-more" className="h-px" />
      {list.isFetchingNextPage && (
        <p className="pb-4 text-center text-sm text-muted-foreground">Loading…</p>
      )}
    </section>
  );
}
