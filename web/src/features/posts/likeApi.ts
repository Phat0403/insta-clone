import { useMutation, useQueryClient } from "@tanstack/react-query";
import { useRef } from "react";
import { apiFetch, readJson } from "@/api/client";
import type { components } from "@/api/schema";
import { cachedPostKeys, updateCachedPost } from "./postsApi";

export type LikeResponse = components["schemas"]["LikeResponse"];

/**
 * Like or unlike: sends the wanted state (PUT/DELETE are idempotent, so repeated clicks are safe),
 * shows it at once, and rolls back on failure. Only the latest click's outcome is applied, so a
 * slow earlier response cannot overwrite a newer state.
 */
export function useSetLiked(postId: string) {
  const queryClient = useQueryClient();
  const latest = useRef(0);
  return useMutation({
    mutationFn: async (liked: boolean) =>
      readJson<LikeResponse>(
        await apiFetch(`/api/v1/posts/${encodeURIComponent(postId)}/like`, {
          method: liked ? "PUT" : "DELETE",
        }),
      ),
    onMutate: async (liked) => {
      const version = ++latest.current;
      const keys = cachedPostKeys(postId);
      await Promise.all(keys.map((queryKey) => queryClient.cancelQueries({ queryKey })));
      const previous = keys.flatMap((queryKey) => queryClient.getQueriesData({ queryKey }));
      updateCachedPost(queryClient, postId, (post) =>
        post.likedByMe === liked
          ? post
          : { ...post, likedByMe: liked, likeCount: post.likeCount + (liked ? 1 : -1) },
      );
      return { previous, version };
    },
    onError: (_error, _liked, context) => {
      if (context?.version === latest.current) {
        context.previous.forEach(([key, post]) => queryClient.setQueryData(key, post));
      }
    },
    onSuccess: (result, _liked, context) => {
      if (context.version === latest.current) {
        updateCachedPost(queryClient, postId, (post) => ({
          ...post,
          likedByMe: result.liked,
          likeCount: result.likeCount,
        }));
      }
    },
  });
}
