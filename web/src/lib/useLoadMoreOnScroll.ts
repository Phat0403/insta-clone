import { useEffect, useRef } from "react";

interface PagedQuery {
  hasNextPage: boolean;
  isFetchingNextPage: boolean;
  fetchNextPage: () => Promise<unknown>;
}

/** Infinite scroll: returns a ref for an element at the end of the list; the next page loads when it scrolls into view. */
export function useLoadMoreOnScroll<T extends Element>({
  hasNextPage,
  isFetchingNextPage,
  fetchNextPage,
}: PagedQuery) {
  const sentinel = useRef<T>(null);

  useEffect(() => {
    const element = sentinel.current;
    if (!element || !hasNextPage) {
      return;
    }
    const observer = new IntersectionObserver((entries) => {
      if (entries.some((entry) => entry.isIntersecting) && !isFetchingNextPage) {
        void fetchNextPage();
      }
    });
    observer.observe(element);
    return () => observer.disconnect();
  }, [hasNextPage, isFetchingNextPage, fetchNextPage]);

  return sentinel;
}
