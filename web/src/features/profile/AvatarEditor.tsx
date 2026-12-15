import { useId, useState, type ChangeEvent } from "react";
import { ApiError } from "@/api/client";
import { UserAvatar } from "@/components/UserAvatar";
import { Button } from "@/components/ui/button";
import { cn } from "@/lib/utils";
import { ALLOWED_IMAGE_TYPES, UploadError, uploadImage } from "@/media/uploadImage";
import { useRemoveAvatar, useSetAvatar, type Profile } from "./profileApi";

/** Change or remove the avatar: uploads straight to storage, then points the profile at it. */
export function AvatarEditor({ profile }: { profile: Profile }) {
  const inputId = useId();
  const setAvatar = useSetAvatar();
  const removeAvatar = useRemoveAvatar(profile.username);
  const [progress, setProgress] = useState<number | null>(null);
  const [error, setError] = useState<string | null>(null);
  const busy = progress !== null || setAvatar.isPending || removeAvatar.isPending;

  async function onFileChosen(event: ChangeEvent<HTMLInputElement>) {
    const file = event.target.files?.[0];
    event.target.value = "";
    if (!file) {
      return;
    }
    setError(null);
    setProgress(0);
    try {
      const media = await uploadImage(file, "avatar", setProgress);
      await setAvatar.mutateAsync(media.id);
    } catch (e) {
      setError(
        e instanceof UploadError || e instanceof ApiError
          ? e.message
          : "Couldn't change your photo. Try again.",
      );
    } finally {
      setProgress(null);
    }
  }

  async function onRemove() {
    setError(null);
    try {
      await removeAvatar.mutateAsync();
    } catch {
      setError("Couldn't remove your photo. Try again.");
    }
  }

  return (
    <div className="mb-8 flex flex-wrap items-center gap-x-4 gap-y-3 rounded-[20px] bg-secondary p-4">
      <UserAvatar
        username={profile.username}
        url={profile.avatarUrl}
        className="h-14 w-14 text-xl"
      />
      <div className="min-w-0 flex-1">
        <p className="truncate text-base font-bold">{profile.username}</p>
        {profile.displayName && (
          <p className="truncate text-sm text-muted-foreground">{profile.displayName}</p>
        )}
        {progress !== null && (
          <p className="text-xs text-muted-foreground" role="status">
            Uploading {Math.round(progress * 100)}%
          </p>
        )}
        {error && (
          <p className="text-xs text-destructive" role="alert">
            {error}
          </p>
        )}
      </div>
      <div className="flex w-full gap-2 sm:w-auto">
        <Button
          asChild
          size="sm"
          disabled={busy}
          className={cn("flex-1 sm:flex-none", busy && "pointer-events-none opacity-50")}
        >
          <label htmlFor={inputId} className="cursor-pointer">
            Change photo
          </label>
        </Button>
        <input
          id={inputId}
          type="file"
          accept={ALLOWED_IMAGE_TYPES.join(",")}
          className="sr-only"
          aria-label="Choose a profile photo"
          onChange={onFileChosen}
          disabled={busy}
        />
        {profile.avatarUrl && (
          <Button
            type="button"
            size="sm"
            variant="ghost"
            className="flex-1 text-destructive hover:bg-background/60 hover:text-destructive sm:flex-none"
            onClick={onRemove}
            disabled={busy}
          >
            Remove photo
          </Button>
        )}
      </div>
    </div>
  );
}
