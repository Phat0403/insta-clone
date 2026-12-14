import { useState } from "react";
import { Button } from "@/components/ui/button";
import { useProfileFollow, useRowFollow } from "./followApi";

const FOLLOW_FAILED = "Couldn't update. Try again.";

function ToggleButton({
  following,
  onClick,
  size,
}: {
  following: boolean;
  onClick: () => void;
  size?: "sm";
}) {
  return (
    <Button variant={following ? "secondary" : "default"} size={size ?? "sm"} onClick={onClick}>
      {following ? "Following" : "Follow"}
    </Button>
  );
}

/** Follow button on a profile page; state and count live in the cached profile. */
export function ProfileFollowButton({
  username,
  following,
}: {
  username: string;
  following: boolean;
}) {
  const follow = useProfileFollow(username);
  return (
    <div className="flex items-center gap-3">
      <ToggleButton following={following} onClick={() => follow.mutate(!following)} />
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
    <div className="flex items-center gap-2">
      {follow.isError && (
        <span role="alert" className="text-xs text-destructive">
          {FOLLOW_FAILED}
        </span>
      )}
      <ToggleButton following={following} onClick={toggle} />
    </div>
  );
}
