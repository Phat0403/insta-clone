import { useState } from "react";
import { cn } from "@/lib/utils";

/**
 * Round avatar: the image when there is one (and it loads), otherwise the username's initial.
 * `ring` draws Instagram's story gradient around it (2 px gradient, 2 px background gap).
 */
export function UserAvatar({
  username,
  url,
  className,
  ring = false,
}: {
  username: string;
  url: string | null | undefined;
  className?: string;
  ring?: boolean;
}) {
  const [failedUrl, setFailedUrl] = useState<string | null>(null);
  const showImage = url && url !== failedUrl;
  if (ring) {
    return (
      <span className="shrink-0 rounded-full bg-brand p-[2px]">
        <span className="block rounded-full bg-background p-[2px]">
          <UserAvatar username={username} url={url} className={className} />
        </span>
      </span>
    );
  }
  return (
    <span
      className={cn(
        "flex shrink-0 items-center justify-center overflow-hidden rounded-full bg-brand font-semibold text-white",
        className,
      )}
    >
      {showImage ? (
        <img
          src={url}
          alt={`${username}'s profile picture`}
          className="h-full w-full object-cover"
          onError={() => setFailedUrl(url)}
        />
      ) : (
        <span aria-hidden="true">{username[0]?.toUpperCase()}</span>
      )}
    </span>
  );
}
