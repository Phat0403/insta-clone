/** How often the author's view asks again while a post is processed, and for how long. */
export const PROCESSING_POLL_MS = 2_000;
export const PROCESSING_POLL_LIMIT_MS = 60_000;

type Timed = { status: string; createdAt: string };

/** True while a PROCESSING post is young enough to keep waiting for. */
export function isAwaitingProcessing(post: Timed, now = Date.now()): boolean {
  return (
    post.status === "PROCESSING" && now - Date.parse(post.createdAt) < PROCESSING_POLL_LIMIT_MS
  );
}

/** `refetchInterval` for queries holding posts: poll while one of them is still being processed. */
export function processingPollInterval(posts: Timed[], now = Date.now()): number | false {
  return posts.some((post) => isAwaitingProcessing(post, now)) ? PROCESSING_POLL_MS : false;
}
