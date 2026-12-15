import { useSetLiked } from "./likeApi";
import type { Post } from "./postsApi";

/** What the like controls need from `useSetLiked`. */
export interface SetLiked {
  mutate: (liked: boolean) => void;
  isError: boolean;
}

/**
 * One like mutation per shown post, shared by the Like button and double-tap, so the newest
 * request wins whichever control sent it. Double-tap only ever likes.
 */
export function useLike(post: Post): { setLiked: SetLiked; likeFromDoubleTap: () => void } {
  const setLiked = useSetLiked(post.id);
  return {
    setLiked,
    likeFromDoubleTap: () => {
      if (!post.likedByMe) {
        setLiked.mutate(true);
      }
    },
  };
}
