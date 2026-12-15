import { Plus } from "lucide-react";
import { InertButton } from "@/components/InertButton";
import { UserAvatar } from "@/components/UserAvatar";
import type { Post } from "@/features/posts/postsApi";
import { cn } from "@/lib/utils";

const MAX_AUTHORS = 20;

type Author = Post["author"];

/** The distinct authors of the loaded posts in feed order, without the viewer, at most 20. */
function storyAuthors(posts: Post[], viewerId: string | undefined): Author[] {
  const seen = new Set<string>();
  const authors: Author[] = [];
  for (const { author } of posts) {
    if (author.id === viewerId || seen.has(author.id)) {
      continue;
    }
    seen.add(author.id);
    authors.push(author);
    if (authors.length === MAX_AUTHORS) {
      break;
    }
  }
  return authors;
}

/**
 * Instagram's stories row: the viewer first, then the feed's authors. Stories do not exist yet,
 * so every entry is inert. It scrolls sideways on its own, without a visible scrollbar.
 */
export function StoriesTray({
  viewer,
  posts,
}: {
  viewer: { id: string | undefined; username: string; avatarUrl: string | null | undefined };
  posts: Post[];
}) {
  return (
    <ul
      aria-label="Stories"
      className="flex gap-3 overflow-x-auto overscroll-x-contain border-b border-border px-3 py-3 md:border-0 [scrollbar-width:none] md:gap-4 md:px-0 md:py-2 [&::-webkit-scrollbar]:hidden"
    >
      <li className="shrink-0">
        <InertButton aria-label="Your story" className={ENTRY}>
          <span className="relative p-1">
            <UserAvatar username={viewer.username} url={viewer.avatarUrl} className={AVATAR} />
            <span className="absolute bottom-1 right-1 flex h-5 w-5 items-center justify-center rounded-full border-2 border-background bg-primary text-white">
              <Plus className="h-3 w-3" strokeWidth={3} />
            </span>
          </span>
          <span className={cn(LABEL, "text-muted-foreground")}>Your story</span>
        </InertButton>
      </li>
      {storyAuthors(posts, viewer.id).map((author) => (
        <li key={author.id} className="shrink-0">
          <InertButton aria-label={`Story by ${author.username}`} className={ENTRY}>
            <UserAvatar username={author.username} url={author.avatarUrl} className={AVATAR} ring />
            <span className={LABEL}>{author.username}</span>
          </InertButton>
        </li>
      ))}
    </ul>
  );
}

const ENTRY = "flex w-[66px] flex-col items-center gap-1 md:w-[74px]";
const AVATAR = "h-14 w-14 text-xl md:h-[58px] md:w-[58px]";
const LABEL = "w-full truncate text-center text-xs";
