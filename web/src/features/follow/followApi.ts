import { useInfiniteQuery, useMutation, useQueryClient } from "@tanstack/react-query";
import { apiFetch, readJson } from "@/api/client";
import type { components } from "@/api/schema";
import { useAuth } from "@/auth/useAuth";
import { feedKey } from "@/features/posts/postsApi";
import { profileKey, type Profile } from "@/features/profile/profileApi";

export type FollowResponse = components["schemas"]["FollowResponse"];
export type UserPage = components["schemas"]["UserPage"];
export type UserListItem = components["schemas"]["UserListItem"];
export type FollowListKind = "followers" | "following";

export async function setFollowing(username: string, follow: boolean): Promise<FollowResponse> {
  return readJson<FollowResponse>(
    await apiFetch(`/api/v1/users/${encodeURIComponent(username)}/follow`, {
      method: follow ? "PUT" : "DELETE",
    }),
  );
}

/** After any follow change: the viewer's following count, every follow list and the feed may be stale. */
function useInvalidateAfterFollow() {
  const queryClient = useQueryClient();
  const { state } = useAuth();
  return () => {
    if (state.user) {
      void queryClient.invalidateQueries({ queryKey: profileKey(state.user.username) });
    }
    void queryClient.invalidateQueries({ queryKey: ["follows"] });
    void queryClient.invalidateQueries({ queryKey: feedKey });
  };
}

/**
 * Follow toggle on a profile page: updates the cached profile at once (button and count), rolls
 * back if the request fails, then takes the server's follower count.
 */
export function useProfileFollow(username: string) {
  const queryClient = useQueryClient();
  const invalidate = useInvalidateAfterFollow();
  const key = profileKey(username);
  return useMutation({
    mutationFn: (follow: boolean) => setFollowing(username, follow),
    onMutate: async (follow) => {
      await queryClient.cancelQueries({ queryKey: key });
      const previous = queryClient.getQueryData<Profile>(key);
      if (previous && previous.followedByMe !== follow) {
        queryClient.setQueryData<Profile>(key, {
          ...previous,
          followedByMe: follow,
          followerCount: previous.followerCount + (follow ? 1 : -1),
        });
      }
      return { previous };
    },
    onError: (_error, _follow, context) => {
      if (context?.previous) {
        queryClient.setQueryData(key, context.previous);
      }
    },
    onSuccess: (result) => {
      queryClient.setQueryData<Profile>(key, (profile) =>
        profile
          ? { ...profile, followedByMe: result.following, followerCount: result.followerCount }
          : profile,
      );
    },
    onSettled: invalidate,
  });
}

/** Follow toggle for a row in a list, where there is no profile cache entry to update. */
export function useRowFollow(username: string) {
  const invalidate = useInvalidateAfterFollow();
  return useMutation({
    mutationFn: (follow: boolean) => setFollowing(username, follow),
    onSettled: invalidate,
  });
}

export function useFollowList(username: string, kind: FollowListKind) {
  return useInfiniteQuery({
    queryKey: ["follows", username.toLowerCase(), kind],
    queryFn: async ({ pageParam }) => {
      const query = pageParam ? `?cursor=${encodeURIComponent(pageParam)}` : "";
      return readJson<UserPage>(
        await apiFetch(`/api/v1/users/${encodeURIComponent(username)}/${kind}${query}`),
      );
    },
    initialPageParam: null as string | null,
    getNextPageParam: (page) => page.nextCursor,
  });
}
