import {
  useInfiniteQuery,
  useMutation,
  useQuery,
  useQueryClient,
  type QueryClient,
} from "@tanstack/react-query";
import { apiFetch, jsonBody, readJson, toApiError } from "@/api/client";
import type { components } from "@/api/schema";
import { useAuth } from "@/auth/useAuth";
import { profileKey } from "@/features/profile/profileApi";

export type Post = components["schemas"]["Post"];
export type PostGridPage = components["schemas"]["PostGridPage"];
export type CreatePostRequest = components["schemas"]["CreatePostRequest"];

export const MAX_POST_PHOTOS = 10;
export const MAX_CAPTION = 2_200;

export const postKey = (postId: string) => ["post", postId] as const;
export const profilePostsKey = (username: string) => ["posts", username.toLowerCase()] as const;

/** Updates every cached copy of a post (the post page now; feed pages add their own queries here). */
export function updateCachedPost(
  queryClient: QueryClient,
  postId: string,
  update: (post: Post) => Post,
) {
  queryClient.setQueriesData<Post>({ queryKey: postKey(postId) }, (post) =>
    post ? update(post) : post,
  );
}

export function usePost(postId: string) {
  return useQuery({
    queryKey: postKey(postId),
    queryFn: async () =>
      readJson<Post>(await apiFetch(`/api/v1/posts/${encodeURIComponent(postId)}`)),
  });
}

/** A user's posts for the profile grid, newest first. */
export function useProfilePosts(username: string) {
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
  });
}

/** After a create or delete: the author's grid and posts count are stale. */
function useInvalidateOwnPosts() {
  const queryClient = useQueryClient();
  const { state } = useAuth();
  return () => {
    if (state.user) {
      void queryClient.invalidateQueries({ queryKey: profilePostsKey(state.user.username) });
      void queryClient.invalidateQueries({ queryKey: profileKey(state.user.username) });
    }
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
