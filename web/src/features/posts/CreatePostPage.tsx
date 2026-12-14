// Layout ported from vibeX src/pages/CreatePost.tsx (MIT, see THIRD_PARTY_NOTICES.md).
import { ChevronLeft, ChevronRight, ImagePlus, X } from "lucide-react";
import { useEffect, useId, useRef, useState, type ChangeEvent, type FormEvent } from "react";
import { useNavigate } from "react-router-dom";
import { ApiError } from "@/api/client";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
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

/** `/create`: pick up to 10 photos, order them, write a caption, upload one by one, publish. */
export function CreatePostPage() {
  const inputId = useId();
  const navigate = useNavigate();
  const createPost = useCreatePost();
  const [photos, setPhotos] = useState<Photo[]>([]);
  const [caption, setCaption] = useState("");
  const [publishing, setPublishing] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const captionLength = codePointLength(caption);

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

  function onFilesChosen(event: ChangeEvent<HTMLInputElement>) {
    const files = [...(event.target.files ?? [])];
    event.target.value = "";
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

  return (
    <div className="mx-auto max-w-2xl">
      <Card>
        <CardHeader>
          <CardTitle>Create new post</CardTitle>
        </CardHeader>
        <CardContent>
          <form onSubmit={onPublish} className="space-y-6">
            {photos.length > 0 && (
              <ol className="grid grid-cols-3 gap-2 sm:grid-cols-5" aria-label="Selected photos">
                {photos.map((photo, index) => (
                  <li
                    key={photo.key}
                    className="relative aspect-square overflow-hidden rounded-md bg-muted"
                  >
                    <img
                      src={photo.previewUrl}
                      alt={`Photo ${index + 1}`}
                      className="h-full w-full object-cover"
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
                      <div className="absolute inset-x-0 top-0 flex justify-between p-1">
                        <span className="flex gap-1">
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
            )}

            {photos.length < MAX_POST_PHOTOS && !publishing && (
              <label
                htmlFor={inputId}
                className={cn(
                  "flex w-full cursor-pointer flex-col items-center justify-center rounded-lg border-2 border-dashed hover:bg-muted/50",
                  photos.length === 0 ? "h-64" : "h-20",
                )}
              >
                <ImagePlus className="mb-2 h-8 w-8 text-muted-foreground" />
                <span className="text-sm text-muted-foreground">
                  {photos.length === 0 ? "Choose photos" : "Add more photos"}
                </span>
                <span className="text-xs text-muted-foreground">
                  JPEG, PNG or WebP, up to 20 MB each, {MAX_POST_PHOTOS} per post
                </span>
                <input
                  id={inputId}
                  type="file"
                  multiple
                  accept={ALLOWED_IMAGE_TYPES.join(",")}
                  className="sr-only"
                  aria-label="Choose photos"
                  onChange={onFilesChosen}
                />
              </label>
            )}

            <div className="space-y-2">
              <div className="flex items-center justify-between">
                <Label htmlFor="caption">Caption</Label>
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
              <Textarea
                id="caption"
                placeholder="Write a caption..."
                value={caption}
                onChange={(event) => setCaption(event.target.value)}
                rows={4}
                disabled={publishing}
                className="resize-none"
              />
            </div>

            {error && (
              <p className="text-sm text-destructive" role="alert">
                {error}
              </p>
            )}

            <Button
              type="submit"
              className="w-full"
              disabled={photos.length === 0 || captionLength > MAX_CAPTION || publishing}
            >
              {publishing ? "Sharing…" : "Share"}
            </Button>
          </form>
        </CardContent>
      </Card>
    </div>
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
  children: React.ReactNode;
}) {
  if (hidden) {
    return <span className="h-5 w-5" />;
  }
  return (
    <button
      type="button"
      aria-label={label}
      onClick={onClick}
      className="flex h-5 w-5 items-center justify-center rounded-full bg-black/60 text-white hover:bg-black/80"
    >
      {children}
    </button>
  );
}
