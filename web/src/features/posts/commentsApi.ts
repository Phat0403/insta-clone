import {
  useInfiniteQuery,
  useMutation,
  useQueryClient,
  type InfiniteData,
} from "@tanstack/react-query";
import { apiFetch, jsonBody, readJson, toApiError } from "@/api/client";
import type { components } from "@/api/schema";
import { updateCachedPost } from "./postsApi";

export type Comment = components["schemas"]["Comment"];
export type CommentPage = components["schemas"]["CommentPage"];

export const MAX_COMMENT = 500;

export const commentsKey = (postId: string) => ["comments", postId] as const;

/** Newest first; more pages load on request. */
export function useComments(postId: string) {
  return useInfiniteQuery({
    queryKey: commentsKey(postId),
    queryFn: async ({ pageParam }) => {
      const query = pageParam ? `?cursor=${encodeURIComponent(pageParam)}` : "";
      return readJson<CommentPage>(
        await apiFetch(`/api/v1/posts/${encodeURIComponent(postId)}/comments${query}`),
      );
    },
    initialPageParam: null as string | null,
    getNextPageParam: (page) => page.nextCursor,
  });
}

/** Adds a comment: it goes to the top of the loaded list and the post's count goes up. */
export function useAddComment(postId: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async (text: string) =>
      readJson<Comment>(
        await apiFetch(`/api/v1/posts/${encodeURIComponent(postId)}/comments`, jsonBody({ text })),
      ),
    onSuccess: (comment) => {
      queryClient.setQueryData<InfiniteData<CommentPage, string | null>>(
        commentsKey(postId),
        (data) => {
          const [first, ...rest] = data?.pages ?? [];
          return data && first
            ? { ...data, pages: [{ ...first, items: [comment, ...first.items] }, ...rest] }
            : data;
        },
      );
      updateCachedPost(queryClient, postId, (post) => ({
        ...post,
        commentCount: post.commentCount + 1,
      }));
    },
  });
}

export function useDeleteComment(postId: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async (commentId: string) => {
      const response = await apiFetch(`/api/v1/comments/${encodeURIComponent(commentId)}`, {
        method: "DELETE",
      });
      if (!response.ok) {
        throw await toApiError(response);
      }
    },
    onSuccess: (_result, commentId) => {
      queryClient.setQueryData<InfiniteData<CommentPage, string | null>>(
        commentsKey(postId),
        (data) =>
          data && {
            ...data,
            pages: data.pages.map((page) => ({
              ...page,
              items: page.items.filter((comment) => comment.id !== commentId),
            })),
          },
      );
      updateCachedPost(queryClient, postId, (post) => ({
        ...post,
        commentCount: Math.max(0, post.commentCount - 1),
      }));
    },
  });
}
