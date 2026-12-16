// Profile header ported from vibeX src/pages/Profile.tsx (MIT, see THIRD_PARTY_NOTICES.md).
import { Bookmark, Ellipsis, Grid3x3, Plus, Settings, SquareUser } from "lucide-react";
import type { ReactNode } from "react";
import { Link, useParams } from "react-router-dom";
import { ApiError } from "@/api/client";
import { useAuth } from "@/auth/useAuth";
import { FullPageSpinner } from "@/auth/RequireAuth";
import { InertButton } from "@/components/InertButton";
import { UserAvatar } from "@/components/UserAvatar";
import { Button, buttonVariants } from "@/components/ui/button";
import { ProfileFollowButton } from "@/features/follow/FollowButton";
import { MessageButton } from "@/features/messages/MessageButton";
import { ProfilePostsGrid } from "@/features/posts/ProfilePostsGrid";
import { cn } from "@/lib/utils";
import { useProfile } from "./profileApi";

const secondaryButton = cn(
  buttonVariants({ variant: "secondary", size: "sm" }),
  "flex-1 px-3 md:flex-none md:px-4",
);
const iconButton =
  "flex h-8 w-8 shrink-0 items-center justify-center rounded-lg transition-opacity hover:opacity-60";

/*
 * One header, two arrangements (a single DOM so every name stays unique):
 * phones put the name and bio under the avatar row and the counts in a bordered row at the bottom;
 * from md the avatar spans the left column and title, counts and bio stack on the right.
 */
const headerAreas = cn(
  "grid grid-cols-[auto_minmax(0,1fr)] items-center gap-x-7",
  "[grid-template-areas:'avatar_title'_'bio_bio'_'highlights_highlights'_'counts_counts']",
  "md:grid-cols-[minmax(0,1fr)_minmax(0,2fr)] md:items-start md:gap-x-[30px]",
  "md:[grid-template-areas:'avatar_title'_'avatar_counts'_'avatar_bio'_'highlights_highlights']",
);

export function ProfilePage() {
  const { username = "" } = useParams();
  const { state } = useAuth();
  const { data: profile, error, isPending } = useProfile(username);

  if (isPending) {
    return <FullPageSpinner />;
  }
  if (error) {
    return error instanceof ApiError && error.status === 404 ? <UserNotFound /> : <LoadFailed />;
  }

  const isOwnProfile = state.user?.username === profile.username;
  const counts = [
    { label: profile.postCount === 1 ? "post" : "posts", value: profile.postCount, to: null },
    {
      label: profile.followerCount === 1 ? "follower" : "followers",
      value: profile.followerCount,
      to: `/${profile.username}/followers`,
    },
    { label: "following", value: profile.followingCount, to: `/${profile.username}/following` },
  ];

  return (
    <section className="mx-auto max-w-[935px] px-4 pt-4 md:px-5 md:pt-[30px]">
      <header className={headerAreas}>
        <div className="flex justify-center [grid-area:avatar] md:row-span-3">
          <UserAvatar
            username={profile.username}
            url={profile.avatarUrl}
            className="h-[77px] w-[77px] text-3xl md:h-[150px] md:w-[150px] md:text-6xl"
          />
        </div>

        <div className="flex flex-wrap items-center gap-x-2 gap-y-3 [grid-area:title] md:mb-5 md:gap-x-5 md:pt-2">
          <h1 className="min-w-0 truncate text-xl">{profile.username}</h1>
          <div className="order-3 flex basis-full flex-wrap gap-2 md:order-2 md:basis-auto">
            {isOwnProfile ? (
              <>
                <Button
                  asChild
                  variant="secondary"
                  size="sm"
                  className="flex-1 px-3 md:flex-none md:px-4"
                >
                  <Link to="/accounts/edit">Edit profile</Link>
                </Button>
                <InertButton className={secondaryButton}>View archive</InertButton>
              </>
            ) : (
              <>
                <ProfileFollowButton
                  username={profile.username}
                  following={profile.followedByMe}
                  className="flex-1 md:flex-none"
                />
                <MessageButton username={profile.username} className={secondaryButton} />
              </>
            )}
          </div>
          <InertButton
            aria-label="Options"
            className={cn(iconButton, "order-2 ml-auto md:order-3 md:ml-0")}
          >
            {isOwnProfile ? <Settings className="h-6 w-6" /> : <Ellipsis className="h-6 w-6" />}
          </InertButton>
        </div>

        <ul
          className="-mx-4 mt-5 flex border-t py-3 text-center text-sm [grid-area:counts] md:mx-0 md:mb-5 md:mt-0 md:gap-10 md:border-0 md:py-0 md:text-left md:text-base"
          aria-label="Profile counts"
        >
          {counts.map(({ label, value, to }) => {
            const text = (
              <>
                <span className="block font-semibold md:inline">{value.toLocaleString()}</span>{" "}
                <span className="text-muted-foreground md:text-foreground">{label}</span>
              </>
            );
            return (
              <li key={label} className="flex-1 md:flex-none">
                {to ? <Link to={to}>{text}</Link> : text}
              </li>
            );
          })}
        </ul>

        <div className="mt-4 text-sm [grid-area:bio] md:mt-0">
          <p className="font-semibold" data-testid="display-name">
            {profile.displayName ?? profile.username}
          </p>
          {profile.bio && (
            <p className="whitespace-pre-line" data-testid="bio">
              {profile.bio}
            </p>
          )}
        </div>

        {isOwnProfile && (
          <div className="mt-6 flex gap-4 [grid-area:highlights] md:mt-11 md:gap-12 md:px-11">
            <InertButton
              aria-label="New highlight"
              className="flex w-16 flex-col items-center gap-2 md:w-[87px]"
            >
              <span className="flex h-16 w-16 items-center justify-center rounded-full border bg-background p-[3px] md:h-[87px] md:w-[87px]">
                <span className="flex h-full w-full items-center justify-center rounded-full bg-secondary text-muted-foreground">
                  <Plus className="h-8 w-8 md:h-11 md:w-11" strokeWidth={1.5} />
                </span>
              </span>
              <span className="text-xs font-semibold">New</span>
            </InertButton>
          </div>
        )}
      </header>

      <div className="-mx-4 border-t md:mx-0 md:mt-11">
        <div className="flex justify-around text-xs font-semibold uppercase tracking-[1px] md:justify-center md:gap-[60px]">
          <h2 className="-mt-px flex h-[52px] items-center gap-1.5 border-t border-foreground">
            <Grid3x3 className="h-3 w-3" strokeWidth={2.5} />
            Posts
          </h2>
          {isOwnProfile && (
            <Tab icon={<Bookmark className="h-3 w-3" strokeWidth={2.5} />}>Saved</Tab>
          )}
          <Tab icon={<SquareUser className="h-3 w-3" strokeWidth={2.5} />}>Tagged</Tab>
        </div>
        <ProfilePostsGrid username={profile.username} isOwnProfile={isOwnProfile} />
      </div>
    </section>
  );
}

function Tab({ icon, children }: { icon: ReactNode; children: string }) {
  return (
    <InertButton className="flex h-[52px] items-center gap-1.5 uppercase tracking-[1px] text-muted-foreground hover:text-foreground">
      {icon}
      {children}
    </InertButton>
  );
}

function UserNotFound() {
  return (
    <section className="mx-auto max-w-xl px-4 py-10 text-center">
      <h1 className="text-2xl font-bold">Sorry, this page isn&apos;t available.</h1>
      <p className="mt-6 text-base">
        The link you followed may be broken, or the page may have been removed.{" "}
        <Link to="/" className="text-primary">
          Go back home.
        </Link>
      </p>
    </section>
  );
}

function LoadFailed() {
  return (
    <p className="py-16 text-center text-sm text-muted-foreground">
      Couldn&apos;t load this profile. Try again later.
    </p>
  );
}
