import { keepPreviousData, useQuery } from "@tanstack/react-query";
import { useEffect, useState } from "react";
import { apiFetch, readJson } from "@/api/client";
import type { components } from "@/api/schema";

export type UserSearchResult = components["schemas"]["UserSearchResult"];
type UserSearchResponse = components["schemas"]["UserSearchResponse"];

const USERNAME_CHARS = /^[a-z0-9._]+$/;
export const DEBOUNCE_MS = 250;

/** Same rules as the server: strip, drop one leading @, lowercase. */
export function normalizeQuery(raw: string): string {
  const query = raw.trim();
  return (query.startsWith("@") ? query.slice(1) : query).toLowerCase();
}

/**
 * Type-ahead results for `input`: waits for a pause in typing, needs 2 characters, cancels
 * superseded requests and keeps showing the previous results while the next ones load.
 * Queries no username can match are answered locally with no results.
 */
export function useUserSearch(input: string) {
  const query = normalizeQuery(input);
  const [debounced, setDebounced] = useState(query);
  useEffect(() => {
    const timer = setTimeout(() => setDebounced(query), DEBOUNCE_MS);
    return () => clearTimeout(timer);
  }, [query]);

  const searchable = debounced.length >= 2;
  const matchable = debounced.length <= 30 && USERNAME_CHARS.test(debounced);
  const result = useQuery({
    queryKey: ["user-search", debounced],
    queryFn: async ({ signal }) =>
      readJson<UserSearchResponse>(
        await apiFetch(`/api/v1/search/users?q=${encodeURIComponent(debounced)}`, { signal }),
      ),
    enabled: searchable && matchable,
    staleTime: 30_000,
    placeholderData: keepPreviousData,
  });

  return {
    /** True once there is something to show for the current input (results or "no users"). */
    ready: searchable && query.length >= 2 && (!matchable || result.data !== undefined),
    users: searchable && matchable ? (result.data?.items ?? []) : [],
    isError: result.isError,
  };
}
