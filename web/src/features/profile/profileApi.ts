import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { apiFetch, jsonBody, readJson, toApiError } from "@/api/client";
import type { components } from "@/api/schema";

export type Profile = components["schemas"]["Profile"];
export type UpdateProfileRequest = components["schemas"]["UpdateProfileRequest"];

/** Usernames are case-insensitive, so the cache key is lowercase. */
export const profileKey = (username: string) => ["profile", username.toLowerCase()] as const;

export async function fetchProfile(username: string): Promise<Profile> {
  return readJson<Profile>(await apiFetch(`/api/v1/users/${encodeURIComponent(username)}`));
}

export async function updateProfile(body: UpdateProfileRequest): Promise<Profile> {
  return readJson<Profile>(
    await apiFetch("/api/v1/me/profile", {
      method: "PATCH",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify(body),
    }),
  );
}

export function useProfile(username: string) {
  return useQuery({
    queryKey: profileKey(username),
    queryFn: () => fetchProfile(username),
    // A missing user will not appear by retrying.
    retry: (failureCount, error) =>
      !("status" in error && error.status === 404) && failureCount < 1,
  });
}

/**
 * Saves the caller's profile and writes the result into the cache, so the profile page shows the
 * new values immediately; the entry is still marked stale so the page confirms it with the server.
 */
export function useUpdateProfile() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: updateProfile,
    onSuccess: (profile) => {
      queryClient.setQueryData(profileKey(profile.username), profile);
      void queryClient.invalidateQueries({ queryKey: profileKey(profile.username) });
    },
  });
}

/** Sets an uploaded image as the caller's avatar; the response is the updated profile. */
export function useSetAvatar() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async (mediaId: string) =>
      readJson<Profile>(
        await apiFetch("/api/v1/me/avatar", { ...jsonBody({ mediaId }), method: "PUT" }),
      ),
    onSuccess: (profile) => queryClient.setQueryData(profileKey(profile.username), profile),
  });
}

export function useRemoveAvatar(username: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async () => {
      const response = await apiFetch("/api/v1/me/avatar", { method: "DELETE" });
      if (!response.ok) {
        throw await toApiError(response);
      }
    },
    onSuccess: () =>
      queryClient.setQueryData<Profile>(profileKey(username), (profile) =>
        profile ? { ...profile, avatarUrl: null } : profile,
      ),
  });
}

/** Length as the server counts it (code points), so an emoji counts as one character. */
export function codePointLength(value: string): number {
  return [...value].length;
}
