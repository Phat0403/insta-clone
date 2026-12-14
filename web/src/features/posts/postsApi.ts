import {
  useInfiniteQuery,
  useMutation,
  useQuery,
  useQueryClient,
  type InfiniteData,
  type QueryClient,
} from "@tanstack/react-query";
import { useRef } from "react";
import { apiFetch, jsonBody, readJson, toApiError } from "@/api/client";
import type { components } from "@/api/schema";
import { useAuth } from "@/auth/useAuth";
import { profileKey } from "@/features/profile/profileApi";
import { PROCESSING_POLL_LIMIT_MS, PROCESSING_POLL_MS, processingPollInterval } from "./processing";

export type Post = components["schemas"]["Post"];
export type PostGridPage = components["schemas"]["PostGridPage"];
export type CreatePostRequest = components["schemas"]["CreatePostRequest"];
export type FeedPage = components["schemas"]["FeedPage"];

export const MAX_POST_PHOTOS = 10;
export const MAX_CAPTION = 2_200;

export const postKey = (postId: string) => ["post", postId] as const;
export const profilePostsKey = (username: string) => ["posts", username.toLowerCase()] as const;
export const feedKey = ["feed"] as const;

/** Queries that hold a copy of the post: its own page and the home feed. */
export const cachedPostKeys = (postId: string) => [postKey(postId), feedKey];

/** Updates every cached copy of a post: the post page and any feed page showing it. */
export function updateCachedPost(
  queryClient: QueryClient,
  postId: string,
  update: (post: Post) => Post,
) {
  queryClient.setQueriesData<Post>({ queryKey: postKey(postId) }, (post) =>
    post ? update(post) : post,
  );
  queryClient.setQueriesData<InfiniteData<FeedPage, string | null>>(
    { queryKey: feedKey },
    (data) =>
      data && {
        ...data,
        pages: data.pages.map((page) => ({
          ...page,
          items: page.items.map((item) => (item.id === postId ? update(item) : item)),
        })),
      },
  );
}

/** One post; while it is being processed (the author's view), asked for again every 2 s. */
export function usePost(postId: string) {
  return useQuery({
    queryKey: postKey(postId),
    queryFn: async () =>
      readJson<Post>(await apiFetch(`/api/v1/posts/${encodeURIComponent(postId)}`)),
    refetchInterval: (query) => processingPollInterval(query.state.data ? [query.state.data] : []),
  });
}

/**
 * A user's posts for the profile grid, newest first. Grid items carry no creation time, so the
 * 60 s polling limit counts from when this view first saw a processing post.
 */
export function useProfilePosts(username: string) {
  const processingSince = useRef<number | null>(null);
  return useInfiniteQuery({
    queryKey: profilePostsKey(username),
    queryFn: async ({ pageParam }) => {
      const query = pageParam ? `?cursor=${encodeURIComponent(pageParam)}` : "";
      return readJson<PostGridPage>(
        await apiFetch(`/api/v1/users/${encodeURIComponent(username)}/posts${query}`),
      );
    },
    initialPageParam: null as string | null,
    getNextPageParam: (page) => page.nextCursor,
    refetchInterval: (query) => {
      const processing = (query.state.data?.pages ?? []).some((page) =>
        page.items.some((item) => item.status === "PROCESSING"),
      );
      if (!processing) {
        processingSince.current = null;
        return false;
      }
      processingSince.current ??= Date.now();
      return Date.now() - processingSince.current < PROCESSING_POLL_LIMIT_MS
        ? PROCESSING_POLL_MS
        : false;
    },
  });
}

/** After a create or delete: the author's grid, posts count and feed are stale. */
function useInvalidateOwnPosts() {
  const queryClient = useQueryClient();
  const { state } = useAuth();
  return () => {
    if (state.user) {
      void queryClient.invalidateQueries({ queryKey: profilePostsKey(state.user.username) });
      void queryClient.invalidateQueries({ queryKey: profileKey(state.user.username) });
    }
    void queryClient.invalidateQueries({ queryKey: feedKey });
  };
}

export function useCreatePost() {
  const invalidate = useInvalidateOwnPosts();
  return useMutation({
    mutationFn: async (body: CreatePostRequest) =>
      readJson<Post>(await apiFetch("/api/v1/posts", jsonBody(body))),
    onSuccess: invalidate,
  });
}

export function useDeletePost(postId: string) {
  const queryClient = useQueryClient();
  const invalidate = useInvalidateOwnPosts();
  return useMutation({
    mutationFn: async () => {
      const response = await apiFetch(`/api/v1/posts/${encodeURIComponent(postId)}`, {
        method: "DELETE",
      });
      if (!response.ok) {
        throw await toApiError(response);
      }
    },
    onSuccess: () => {
      queryClient.removeQueries({ queryKey: postKey(postId) });
      invalidate();
    },
  });
}
