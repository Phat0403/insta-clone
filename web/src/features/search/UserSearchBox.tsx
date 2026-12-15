import { Search } from "lucide-react";
import { useEffect, useId, useRef, useState, type KeyboardEvent } from "react";
import { useNavigate } from "react-router-dom";
import { UserAvatar } from "@/components/UserAvatar";
import { cn } from "@/lib/utils";
import { useUserSearch, type UserSearchResult } from "./searchApi";

/**
 * Username type-ahead (WAI-ARIA combobox with a listbox popup). `dropdown` floats the results under
 * the box (phone top bar); `panel` lists them in place under it (the desktop search panel).
 */
export function UserSearchBox({
  className,
  variant = "dropdown",
  autoFocus = false,
  onSelect,
}: {
  className?: string;
  variant?: "dropdown" | "panel";
  autoFocus?: boolean;
  /** Called after a result has been chosen and its profile opened. */
  onSelect?: () => void;
}) {
  const navigate = useNavigate();
  const listId = useId();
  const container = useRef<HTMLDivElement>(null);
  const [input, setInput] = useState("");
  const [open, setOpen] = useState(false);
  const [active, setActive] = useState(-1);
  const { ready, users, isError } = useUserSearch(input);
  const expanded = open && ready;
  const panel = variant === "panel";

  // Close a floating dropdown when clicking anywhere else; the panel closes as a whole instead.
  useEffect(() => {
    if (panel) {
      return;
    }
    function onPointerDown(event: PointerEvent) {
      if (!container.current?.contains(event.target as Node)) {
        setOpen(false);
      }
    }
    document.addEventListener("pointerdown", onPointerDown);
    return () => document.removeEventListener("pointerdown", onPointerDown);
  }, [panel]);

  function select(user: UserSearchResult) {
    setInput("");
    setOpen(false);
    setActive(-1);
    navigate(`/${user.username}`);
    onSelect?.();
  }

  function onKeyDown(event: KeyboardEvent<HTMLInputElement>) {
    if (event.key === "Escape") {
      setOpen(false);
      setActive(-1);
      return;
    }
    if (!expanded || users.length === 0) {
      return;
    }
    if (event.key === "ArrowDown") {
      event.preventDefault();
      setActive((current) => (current + 1) % users.length);
    } else if (event.key === "ArrowUp") {
      event.preventDefault();
      setActive((current) => (current <= 0 ? users.length - 1 : current - 1));
    } else if (event.key === "Enter" && active >= 0) {
      event.preventDefault();
      select(users[active]!);
    }
  }

  const optionId = (index: number) => `${listId}-option-${index}`;

  const results = (
    <>
      <ul id={listId} role="listbox" aria-label="Users">
        {users.map((user, index) => (
          <li
            key={user.id}
            id={optionId(index)}
            role="option"
            aria-selected={index === active}
            // Keep focus in the input so the click is not lost to a blur.
            onPointerDown={(event) => event.preventDefault()}
            onClick={() => select(user)}
            onMouseEnter={() => setActive(index)}
            className={cn(
              "flex cursor-pointer items-center gap-3",
              panel ? "px-6 py-2" : "px-4 py-2",
              index === active && "bg-black/5 dark:bg-white/10",
            )}
          >
            <UserAvatar
              username={user.username}
              url={user.avatarUrl}
              className={cn("shrink-0", panel ? "h-11 w-11 text-base" : "h-9 w-9 text-sm")}
            />
            <span className="min-w-0">
              <span className="block truncate text-sm font-semibold">{user.username}</span>
              <span className="block truncate text-sm text-muted-foreground">
                {user.displayName ?? `${user.followerCount.toLocaleString("en-US")} followers`}
              </span>
            </span>
          </li>
        ))}
      </ul>
      {users.length === 0 && (
        <p
          className={cn(
            "text-sm text-muted-foreground",
            panel ? "px-6 py-3 text-center" : "px-4 py-3",
          )}
          role="status"
        >
          {isError ? "Search is unavailable. Try again." : "No users found"}
        </p>
      )}
    </>
  );

  return (
    <div ref={container} className={cn("relative", className)}>
      <div className={cn("relative", panel && "px-4")}>
        <Search
          className={cn(
            "pointer-events-none absolute top-1/2 h-4 w-4 -translate-y-1/2 text-muted-foreground",
            panel ? "left-8" : "left-4",
          )}
        />
        <input
          type="search"
          role="combobox"
          aria-label="Search users"
          aria-expanded={expanded}
          aria-controls={listId}
          aria-autocomplete="list"
          aria-activedescendant={expanded && active >= 0 ? optionId(active) : undefined}
          placeholder="Search"
          autoComplete="off"
          autoFocus={autoFocus}
          value={input}
          onChange={(event) => {
            setInput(event.target.value);
            setOpen(true);
            setActive(-1);
          }}
          onFocus={() => setOpen(true)}
          onKeyDown={onKeyDown}
          className={cn(
            "w-full rounded-lg bg-secondary pl-10 pr-4 text-sm outline-none placeholder:text-muted-foreground focus:ring-1 focus:ring-ring",
            panel ? "h-10" : "h-9",
          )}
        />
      </div>
      {expanded &&
        (panel ? (
          <div className="mt-6 min-h-0 flex-1 overflow-y-auto border-t pt-3">{results}</div>
        ) : (
          <div className="absolute right-0 top-11 z-50 w-72 max-w-[calc(100vw-2rem)] overflow-hidden rounded-2xl bg-popover py-2 text-popover-foreground shadow-[0_4px_12px_rgba(0,0,0,0.15)]">
            {results}
          </div>
        ))}
    </div>
  );
}
