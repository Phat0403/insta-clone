import { ChevronLeft, ChevronRight, Plus } from "lucide-react";
import { useCallback, useEffect, useRef, useState } from "react";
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

/** Which ends of a horizontally scrolling element still have content past the edge. */
function useScrollEdges() {
  const ref = useRef<HTMLUListElement>(null);
  const [edges, setEdges] = useState({ left: false, right: false });
  const update = useCallback(() => {
    const element = ref.current;
    if (element) {
      // 1 px of slack: zoomed layouts report fractional scroll positions.
      setEdges({
        left: element.scrollLeft > 1,
        right: element.scrollLeft + element.clientWidth < element.scrollWidth - 1,
      });
    }
  }, []);
  useEffect(() => {
    update();
    const element = ref.current;
    if (!element || typeof ResizeObserver === "undefined") {
      return;
    }
    const observer = new ResizeObserver(update);
    observer.observe(element);
    return () => observer.disconnect();
  }, [update]);
  return { ref, edges, update };
}

/**
 * Instagram's stories row: the viewer first, then the feed's authors. Stories do not exist yet,
 * so every entry is inert. It scrolls sideways without a visible scrollbar: by swiping, or with
 * the round arrows at either end once there is more to see in that direction.
 */
export function StoriesTray({
  viewer,
  posts,
}: {
  viewer: { id: string | undefined; username: string; avatarUrl: string | null | undefined };
  posts: Post[];
}) {
  const { ref, edges, update } = useScrollEdges();
  const authors = storyAuthors(posts, viewer.id);

  // The tray's width changes with the number of authors, not only with the window.
  useEffect(update, [authors.length, update]);

  function scrollByPage(direction: 1 | -1) {
    const element = ref.current;
    element?.scrollBy({ left: direction * element.clientWidth * 0.75, behavior: "smooth" });
  }

  return (
    <div className="relative">
      <ul
        ref={ref}
        onScroll={update}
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
        {authors.map((author) => (
          <li key={author.id} className="shrink-0">
            <InertButton aria-label={`Story by ${author.username}`} className={ENTRY}>
              <UserAvatar
                username={author.username}
                url={author.avatarUrl}
                className={AVATAR}
                ring
              />
              <span className={LABEL}>{author.username}</span>
            </InertButton>
          </li>
        ))}
      </ul>
      {edges.left && (
        <button
          type="button"
          aria-label="Previous stories"
          onClick={() => scrollByPage(-1)}
          className={cn(ARROW, "left-2")}
        >
          <ChevronLeft className="h-4 w-4" strokeWidth={3} />
        </button>
      )}
      {edges.right && (
        <button
          type="button"
          aria-label="Next stories"
          onClick={() => scrollByPage(1)}
          className={cn(ARROW, "right-2")}
        >
          <ChevronRight className="h-4 w-4" strokeWidth={3} />
        </button>
      )}
    </div>
  );
}

// Arrows sit over the avatars' centre line. Phones swipe instead, as on Instagram.
const ARROW =
  "absolute top-[38px] hidden h-6 w-6 -translate-y-1/2 items-center justify-center rounded-full bg-white/90 text-neutral-600 shadow-md transition-opacity hover:bg-white md:flex md:top-[37px]";

const ENTRY = "flex w-[66px] flex-col items-center gap-1 md:w-[74px]";
const AVATAR = "h-14 w-14 text-xl md:h-[58px] md:w-[58px]";
const LABEL = "w-full truncate text-center text-xs";
