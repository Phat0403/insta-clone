// Profile header ported from vibeX src/pages/Profile.tsx (MIT, see THIRD_PARTY_NOTICES.md).
import { Grid3x3 } from "lucide-react";
import { Link, useParams } from "react-router-dom";
import { ApiError } from "@/api/client";
import { useAuth } from "@/auth/useAuth";
import { FullPageSpinner } from "@/auth/RequireAuth";
import { UserAvatar } from "@/components/UserAvatar";
import { Button } from "@/components/ui/button";
import { ProfileFollowButton } from "@/features/follow/FollowButton";
import { ProfilePostsGrid } from "@/features/posts/ProfilePostsGrid";
import { useProfile } from "./profileApi";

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
    <section className="mx-auto max-w-4xl">
      <div className="flex flex-col items-center gap-6 md:flex-row md:items-start md:gap-12">
        <UserAvatar
          username={profile.username}
          url={profile.avatarUrl}
          className="h-24 w-24 text-4xl md:h-36 md:w-36"
        />

        <div className="flex-1 space-y-4 text-center md:text-left">
          <div className="flex flex-col items-center gap-3 md:flex-row">
            <h1 className="text-xl">{profile.username}</h1>
            {isOwnProfile ? (
              <Button asChild variant="secondary" size="sm">
                <Link to="/accounts/edit">Edit profile</Link>
              </Button>
            ) : (
              <ProfileFollowButton username={profile.username} following={profile.followedByMe} />
            )}
          </div>

          <ul className="flex justify-center gap-8 md:justify-start" aria-label="Profile counts">
            {counts.map(({ label, value, to }) => {
              const text = (
                <>
                  <span className="font-semibold">{value.toLocaleString()}</span> {label}
                </>
              );
              return <li key={label}>{to ? <Link to={to}>{text}</Link> : text}</li>;
            })}
          </ul>

          <div>
            <p className="font-semibold" data-testid="display-name">
              {profile.displayName ?? profile.username}
            </p>
            {profile.bio && (
              <p className="whitespace-pre-line text-sm" data-testid="bio">
                {profile.bio}
              </p>
            )}
          </div>
        </div>
      </div>

      <div className="mt-10 border-t">
        <h2 className="flex items-center justify-center gap-2 py-4 text-xs font-semibold uppercase tracking-widest">
          <Grid3x3 className="h-3 w-3" />
          Posts
        </h2>
        <ProfilePostsGrid username={profile.username} />
      </div>
    </section>
  );
}

function UserNotFound() {
  return (
    <section className="mx-auto max-w-xl py-16 text-center">
      <h1 className="text-xl font-semibold">Sorry, this page isn&apos;t available.</h1>
      <p className="mt-3 text-sm text-muted-foreground">
        The user may not exist.{" "}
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
