import { AlertCircle, Loader2, Trash2 } from "lucide-react";
import { Button } from "@/components/ui/button";
import { cn } from "@/lib/utils";
import { isAwaitingProcessing } from "./processing";
import { useDeletePost, type Post } from "./postsApi";

/**
 * Shown to the author instead of the photos while a post is not published: a processing
 * indicator (the queries poll meanwhile), or the failure reason with a delete action.
 */
export function PostStatusPanel({
  post,
  className,
  onDeleted,
}: {
  post: Post;
  className?: string;
  onDeleted?: () => void;
}) {
  return (
    <div
      className={cn(
        "flex aspect-[4/5] flex-col items-center justify-center gap-3 bg-secondary p-6 text-center",
        className,
      )}
    >
      {post.status === "FAILED" ? (
        <FailedPost post={post} onDeleted={onDeleted} />
      ) : (
        <div role="status" className="flex flex-col items-center gap-3 text-muted-foreground">
          <span className="flex h-16 w-16 items-center justify-center rounded-full border-2 border-foreground text-foreground">
            <Loader2 className="h-8 w-8 animate-spin" aria-hidden="true" />
          </span>
          <p className="text-base font-semibold text-foreground">Processing</p>
          <p className="max-w-60 text-sm">
            {isAwaitingProcessing(post)
              ? "Your photos will appear here in a few seconds."
              : "Still processing. Check back in a little while."}
          </p>
        </div>
      )}
    </div>
  );
}

function FailedPost({ post, onDeleted }: { post: Post; onDeleted?: () => void }) {
  const deletePost = useDeletePost(post.id);
  return (
    <div role="alert" className="flex flex-col items-center gap-3">
      <span className="flex h-16 w-16 items-center justify-center rounded-full border-2 border-destructive text-destructive">
        <AlertCircle className="h-8 w-8" aria-hidden="true" />
      </span>
      <p className="text-base font-semibold">This post couldn&apos;t be published</p>
      <p className="max-w-60 text-sm text-muted-foreground">{post.failureReason}</p>
      <Button
        variant="destructive"
        size="sm"
        className="mt-1 gap-2"
        disabled={deletePost.isPending}
        onClick={() => deletePost.mutate(undefined, { onSuccess: onDeleted })}
      >
        <Trash2 className="h-4 w-4" />
        Delete post
      </Button>
      {deletePost.isError && (
        <p className="text-xs text-destructive">Couldn&apos;t delete this post. Try again.</p>
      )}
    </div>
  );
}
