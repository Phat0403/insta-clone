/** "now", "5m", "3h", "2d", then a date: how old a post is, Instagram-style. */
export function timeAgo(iso: string, now: number = Date.now()): string {
  const seconds = Math.max(0, Math.floor((now - Date.parse(iso)) / 1000));
  if (seconds < 60) {
    return "now";
  }
  if (seconds < 3_600) {
    return `${Math.floor(seconds / 60)}m`;
  }
  if (seconds < 86_400) {
    return `${Math.floor(seconds / 3_600)}h`;
  }
  if (seconds < 7 * 86_400) {
    return `${Math.floor(seconds / 86_400)}d`;
  }
  return new Date(iso).toLocaleDateString("en-US", { month: "short", day: "numeric" });
}
