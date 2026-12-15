import { ChevronDown } from "lucide-react";
import { useState } from "react";
import { Button } from "@/components/ui/button";
import { cn } from "@/lib/utils";
import { useProfileFollow, useRowFollow } from "./followApi";

const FOLLOW_FAILED = "Couldn't update. Try again.";

/** Instagram's toggle: blue "Follow", grey "Following" (with a chevron on a profile header). */
function ToggleButton({
  following,
  onClick,
  chevron = false,
  className,
}: {
  following: boolean;
  onClick: () => void;
  chevron?: boolean;
  className?: string;
}) {
  return (
    <Button
      variant={following ? "secondary" : "default"}
      size="sm"
      onClick={onClick}
      className={cn("gap-1", className)}
    >
      {following ? "Following" : "Follow"}
      {following && chevron && <ChevronDown />}
    </Button>
  );
}

/** Follow button on a profile page; state and count live in the cached profile. */
export function ProfileFollowButton({
  username,
  following,
  className,
}: {
  username: string;
  following: boolean;
  className?: string;
}) {
  const follow = useProfileFollow(username);
  return (
    <div className={cn("flex items-center gap-3", className)}>
      <ToggleButton
        following={following}
        onClick={() => follow.mutate(!following)}
        chevron
        className="flex-1 md:flex-none"
      />
      {follow.isError && (
        <span role="alert" className="text-xs text-destructive">
          {FOLLOW_FAILED}
        </span>
      )}
    </div>
  );
}

/** Follow button in a list row: optimistic local state, reverted if the request fails. */
export function RowFollowButton({
  username,
  initiallyFollowing,
}: {
  username: string;
  initiallyFollowing: boolean;
}) {
  const [following, setFollowingState] = useState(initiallyFollowing);
  const follow = useRowFollow(username);

  function toggle() {
    const next = !following;
    setFollowingState(next);
    follow.mutate(next, {
      onSuccess: (result) => setFollowingState(result.following),
      onError: () => setFollowingState(!next),
    });
  }

  return (
    <div className="flex shrink-0 items-center gap-2">
      {follow.isError && (
        <span role="alert" className="text-xs text-destructive">
          {FOLLOW_FAILED}
        </span>
      )}
      <ToggleButton following={following} onClick={toggle} />
    </div>
  );
}
