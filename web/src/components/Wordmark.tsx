import { cn } from "@/lib/utils";

/**
 * The app's name in Instagram's script style (Grand Hotel, bundled with the app). The box has a
 * fixed height, so swapping in the web font once it loads does not shift the page below it.
 */
export function Wordmark({ className }: { className?: string }) {
  return (
    <span
      className={cn(
        "inline-block h-[1.25em] whitespace-nowrap font-wordmark leading-[1.25em] tracking-normal",
        className,
      )}
    >
      Instaclone
    </span>
  );
}
