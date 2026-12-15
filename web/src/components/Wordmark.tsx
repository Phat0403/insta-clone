import { cn } from "@/lib/utils";

/** The app's name in Instagram's script style (Grand Hotel, bundled with the app). */
export function Wordmark({ className }: { className?: string }) {
  return (
    <span className={cn("font-wordmark leading-none tracking-normal", className)}>Instaclone</span>
  );
}
