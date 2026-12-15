// Originally ported from vibeX src/pages/CreatePost.tsx (MIT, see THIRD_PARTY_NOTICES.md),
// restyled as Instagram's "Create new post" dialog.
import {
  ChevronDown,
  ChevronLeft,
  ChevronRight,
  Images,
  MapPin,
  Plus,
  Smile,
  X,
} from "lucide-react";
import {
  useEffect,
  useRef,
  useState,
  type ChangeEvent,
  type DragEvent,
  type FormEvent,
  type ReactNode,
} from "react";
import { useNavigate } from "react-router-dom";
import { ApiError } from "@/api/client";
import { useAuth } from "@/auth/useAuth";
import { InertButton } from "@/components/InertButton";
import { UserAvatar } from "@/components/UserAvatar";
import { Button } from "@/components/ui/button";
import { Label } from "@/components/ui/label";
import { Textarea } from "@/components/ui/textarea";
import { codePointLength } from "@/features/profile/profileApi";
import { cn } from "@/lib/utils";
import { ALLOWED_IMAGE_TYPES, UploadError, uploadImage } from "@/media/uploadImage";
import { MAX_CAPTION, MAX_POST_PHOTOS, useCreatePost } from "./postsApi";

interface Photo {
  key: string;
  file: File;
  previewUrl: string;
  /** Set once uploaded and confirmed, so publishing again after a failure does not re-upload. */
  mediaId: string | null;
  progress: number;
}

const ALLOWED_TYPES: readonly string[] = ALLOWED_IMAGE_TYPES;

/** `/create`: pick up to 10 photos, order them, write a caption, upload one by one, publish. */
export function CreatePostPage() {
  const navigate = useNavigate();
  const { state } = useAuth();
  const createPost = useCreatePost();
  const fileInput = useRef<HTMLInputElement>(null);
  const [photos, setPhotos] = useState<Photo[]>([]);
  const [currentKey, setCurrentKey] = useState<string | null>(null);
  const [caption, setCaption] = useState("");
  const [publishing, setPublishing] = useState(false);
  const [dragging, setDragging] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const captionLength = codePointLength(caption);
  const current = photos.find((photo) => photo.key === currentKey) ?? photos[0];
  const canAdd = photos.length < MAX_POST_PHOTOS && !publishing;

  // Preview URLs hold the file in memory until revoked.
  const previews = useRef<string[]>([]);
  useEffect(() => {
    previews.current = photos.map((photo) => photo.previewUrl);
  }, [photos]);
  useEffect(() => () => previews.current.forEach((url) => URL.revokeObjectURL(url)), []);

  function update(key: string, change: Partial<Photo>) {
    setPhotos((current) =>
      current.map((photo) => (photo.key === key ? { ...photo, ...change } : photo)),
    );
  }

  function addFiles(files: File[]) {
    const room = MAX_POST_PHOTOS - photos.length;
    setError(files.length > room ? `A post can have at most ${MAX_POST_PHOTOS} photos.` : null);
    const added = files.slice(0, room).map((file) => ({
      key: crypto.randomUUID(),
      file,
      previewUrl: URL.createObjectURL(file),
      mediaId: null,
      progress: 0,
    }));
    setPhotos((current) => [...current, ...added]);
  }

  function onFilesChosen(event: ChangeEvent<HTMLInputElement>) {
    const files = [...(event.target.files ?? [])];
    event.target.value = "";
    addFiles(files);
  }

  function onDragOver(event: DragEvent) {
    if (!canAdd) return;
    event.preventDefault();
    setDragging(true);
  }

  function onDragLeave(event: DragEvent) {
    if (!event.currentTarget.contains(event.relatedTarget as Node | null)) {
      setDragging(false);
    }
  }

  function onDrop(event: DragEvent) {
    if (!canAdd) return;
    event.preventDefault();
    setDragging(false);
    const dropped = [...event.dataTransfer.files];
    const images = dropped.filter((file) => ALLOWED_TYPES.includes(file.type));
    if (dropped.length > 0 && images.length === 0) {
      setError("Only JPEG, PNG or WebP photos can be added.");
      return;
    }
    addFiles(images);
  }

  function move(index: number, by: -1 | 1) {
    setPhotos((current) => {
      const next = [...current];
      [next[index], next[index + by]] = [next[index + by]!, next[index]!];
      return next;
    });
  }

  function remove(photo: Photo) {
    URL.revokeObjectURL(photo.previewUrl);
    setPhotos((current) => current.filter((other) => other.key !== photo.key));
  }

  async function onPublish(event: FormEvent) {
    event.preventDefault();
    setError(null);
    setPublishing(true);
    try {
      const mediaIds: string[] = [];
      for (const photo of photos) {
        if (photo.mediaId) {
          mediaIds.push(photo.mediaId);
          continue;
        }
        const media = await uploadImage(photo.file, "post", (progress) =>
          update(photo.key, { progress }),
        );
        update(photo.key, { mediaId: media.id, progress: 1 });
        mediaIds.push(media.id);
      }
      const post = await createPost.mutateAsync({ mediaIds, caption });
      navigate(`/p/${post.id}`);
    } catch (e) {
      setError(
        e instanceof UploadError || e instanceof ApiError
          ? e.message
          : "Couldn't publish your post. Try again.",
      );
      setPublishing(false);
    }
  }

  const errorMessage = error && (
    <p className="px-4 py-3 text-center text-sm text-destructive" role="alert">
      {error}
    </p>
  );

  return (
    <div className="mx-auto w-full max-w-[750px] sm:px-4 sm:py-8">
      <form
        onSubmit={onPublish}
        onDragOver={onDragOver}
        onDragLeave={onDragLeave}
        onDrop={onDrop}
        className={cn(
          "overflow-hidden border-b border-border bg-background sm:rounded-xl sm:border",
          dragging && "ring-2 ring-primary",
        )}
      >
        <header className="grid h-11 grid-cols-[1fr_auto_1fr] items-center border-b border-border px-4">
          <span />
          <h1 className="text-base font-semibold">Create new post</h1>
          <div className="flex justify-end">
            {photos.length > 0 && (
              <button
                type="submit"
                className="text-sm font-semibold text-primary hover:text-foreground disabled:pointer-events-none disabled:opacity-30"
                disabled={captionLength > MAX_CAPTION || publishing}
              >
                {publishing ? "Sharing…" : "Share"}
              </button>
            )}
          </div>
        </header>

        {canAdd && (
          <input
            ref={fileInput}
            type="file"
            multiple
            accept={ALLOWED_IMAGE_TYPES.join(",")}
            className="sr-only"
            tabIndex={-1}
            aria-label="Choose photos"
            onChange={onFilesChosen}
          />
        )}

        {current ? (
          <div className="grid md:grid-cols-[minmax(0,1fr)_300px]">
            <div className="flex min-w-0 flex-col border-b border-border md:border-b-0 md:border-r">
              <div className="aspect-square bg-secondary">
                <img
                  src={current.previewUrl}
                  alt={`Preview of photo ${photos.indexOf(current) + 1}`}
                  className="h-full w-full object-contain"
                />
              </div>
              <div className="flex items-center gap-2 overflow-x-auto p-3">
                <ol className="flex gap-2" aria-label="Selected photos">
                  {photos.map((photo, index) => (
                    <li
                      key={photo.key}
                      className={cn(
                        "relative h-16 w-16 shrink-0 overflow-hidden rounded-md bg-muted sm:h-20 sm:w-20",
                        photo === current &&
                          "ring-2 ring-primary ring-offset-2 ring-offset-background",
                      )}
                    >
                      <img
                        src={photo.previewUrl}
                        alt={`Photo ${index + 1}`}
                        className="h-full w-full object-cover"
                      />
                      <button
                        type="button"
                        aria-label={`Show photo ${index + 1}`}
                        aria-pressed={photo === current}
                        onClick={() => setCurrentKey(photo.key)}
                        className="absolute inset-0"
                      />
                      {publishing && !photo.mediaId && (
                        <span
                          className="absolute inset-x-0 bottom-0 bg-black/60 text-center text-xs text-white"
                          role="status"
                        >
                          {Math.round(photo.progress * 100)}%
                        </span>
                      )}
                      {!publishing && (
                        <div className="pointer-events-none absolute inset-x-0 top-0 flex justify-between p-1">
                          <span className="flex gap-0.5">
                            <IconButton
                              label={`Move photo ${index + 1} left`}
                              hidden={index === 0}
                              onClick={() => move(index, -1)}
                            >
                              <ChevronLeft className="h-3 w-3" />
                            </IconButton>
                            <IconButton
                              label={`Move photo ${index + 1} right`}
                              hidden={index === photos.length - 1}
                              onClick={() => move(index, 1)}
                            >
                              <ChevronRight className="h-3 w-3" />
                            </IconButton>
                          </span>
                          <IconButton
                            label={`Remove photo ${index + 1}`}
                            onClick={() => remove(photo)}
                          >
                            <X className="h-3 w-3" />
                          </IconButton>
                        </div>
                      )}
                    </li>
                  ))}
                </ol>
                {canAdd && (
                  <button
                    type="button"
                    aria-label="Add more photos"
                    title="Add more photos"
                    onClick={() => fileInput.current?.click()}
                    className="flex h-12 w-12 shrink-0 items-center justify-center rounded-full border border-border text-muted-foreground hover:bg-secondary"
                  >
                    <Plus className="h-6 w-6" />
                  </button>
                )}
              </div>
            </div>

            <div className="flex flex-col">
              {state.user && (
                <div className="flex items-center gap-3 px-4 pt-4">
                  <UserAvatar
                    username={state.user.username}
                    url={null}
                    className="h-7 w-7 text-xs"
                  />
                  <span className="text-sm font-semibold">{state.user.username}</span>
                </div>
              )}
              <Label htmlFor="caption" className="sr-only">
                Caption
              </Label>
              <Textarea
                id="caption"
                placeholder="Write a caption..."
                value={caption}
                onChange={(event) => setCaption(event.target.value)}
                rows={7}
                disabled={publishing}
                className="resize-none rounded-none border-0 bg-transparent px-4 text-base focus-visible:ring-0 focus-visible:ring-offset-0 md:text-sm"
              />
              <div className="flex items-center justify-between px-4 pb-3">
                <InertButton aria-label="Emoji" className="text-muted-foreground">
                  <Smile className="h-5 w-5" />
                </InertButton>
                <span
                  className={cn(
                    "text-xs",
                    captionLength > MAX_CAPTION ? "text-destructive" : "text-muted-foreground",
                  )}
                  data-testid="caption-counter"
                >
                  {captionLength.toLocaleString("en-US")}/{MAX_CAPTION.toLocaleString("en-US")}
                </span>
              </div>
              <InertRow label="Add location" icon={<MapPin className="h-5 w-5" />} />
              <InertRow label="Accessibility" icon={<ChevronDown className="h-5 w-5" />} />
              <InertRow label="Advanced settings" icon={<ChevronDown className="h-5 w-5" />} />
              {errorMessage}
            </div>
          </div>
        ) : (
          <div
            className={cn(
              "flex h-[min(70vh,700px)] min-h-[420px] flex-col items-center justify-center gap-4 p-6 text-center",
              dragging && "bg-secondary/60",
            )}
          >
            <Images className="h-20 w-20" strokeWidth={1} aria-hidden="true" />
            <p className="text-xl">Drag photos and videos here</p>
            <Button type="button" size="sm" onClick={() => fileInput.current?.click()}>
              Select from computer
            </Button>
            <p className="text-xs text-muted-foreground">
              JPEG, PNG or WebP, up to 20 MB each, {MAX_POST_PHOTOS} per post
            </p>
            {errorMessage}
          </div>
        )}
      </form>
    </div>
  );
}

function InertRow({ label, icon }: { label: string; icon: ReactNode }) {
  return (
    <InertButton className="flex h-11 items-center justify-between border-t border-border px-4 text-left text-base md:text-sm">
      {label}
      {icon}
    </InertButton>
  );
}

function IconButton({
  label,
  hidden = false,
  onClick,
  children,
}: {
  label: string;
  hidden?: boolean;
  onClick: () => void;
  children: ReactNode;
}) {
  if (hidden) {
    return <span className="h-5 w-5" />;
  }
  return (
    <button
      type="button"
      aria-label={label}
      onClick={onClick}
      className="pointer-events-auto flex h-5 w-5 items-center justify-center rounded-full bg-black/60 text-white hover:bg-black/80"
    >
      {children}
    </button>
  );
}
