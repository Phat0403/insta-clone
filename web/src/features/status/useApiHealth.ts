import { useQuery } from "@tanstack/react-query";
import { fetchHealth } from "@/api/client";

export const HEALTH_POLL_MS = 10_000;

/** Polls the API health endpoint; keeps polling after failures so the page recovers on its own. */
export function useApiHealth() {
  return useQuery({
    queryKey: ["api-health"],
    queryFn: fetchHealth,
    refetchInterval: HEALTH_POLL_MS,
  });
}
