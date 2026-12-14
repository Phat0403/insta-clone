import { useState } from "react";
import { cn } from "@/lib/utils";

/** Round avatar: the image when there is one (and it loads), otherwise the username's initial. */
export function UserAvatar({
  username,
  url,
  className,
}: {
  username: string;
  url: string | null | undefined;
  className?: string;
}) {
  const [failedUrl, setFailedUrl] = useState<string | null>(null);
  const showImage = url && url !== failedUrl;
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
