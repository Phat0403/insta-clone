import { Search } from "lucide-react";
import { useEffect, useId, useRef, useState, type KeyboardEvent } from "react";
import { useNavigate } from "react-router-dom";
import { UserAvatar } from "@/components/UserAvatar";
import { cn } from "@/lib/utils";
import { useUserSearch, type UserSearchResult } from "./searchApi";

/** Username type-ahead in the top bar (WAI-ARIA combobox with a listbox popup). */
export function UserSearchBox({ className }: { className?: string }) {
  const navigate = useNavigate();
  const listId = useId();
  const container = useRef<HTMLDivElement>(null);
  const [input, setInput] = useState("");
  const [open, setOpen] = useState(false);
  const [active, setActive] = useState(-1);
  const { ready, users, isError } = useUserSearch(input);
  const expanded = open && ready;

  // Close when clicking anywhere else.
  useEffect(() => {
    function onPointerDown(event: PointerEvent) {
      if (!container.current?.contains(event.target as Node)) {
        setOpen(false);
      }
    }
    document.addEventListener("pointerdown", onPointerDown);
    return () => document.removeEventListener("pointerdown", onPointerDown);
  }, []);

  function select(user: UserSearchResult) {
    setInput("");
    setOpen(false);
    setActive(-1);
    navigate(`/${user.username}`);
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

  return (
    <div ref={container} className={cn("relative", className)}>
      <Search className="pointer-events-none absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 text-muted-foreground" />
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
        value={input}
        onChange={(event) => {
          setInput(event.target.value);
          setOpen(true);
          setActive(-1);
        }}
        onFocus={() => setOpen(true)}
        onKeyDown={onKeyDown}
        className="h-9 w-full rounded-lg bg-muted pl-9 pr-3 text-sm outline-none placeholder:text-muted-foreground focus:ring-1 focus:ring-ring"
      />
      {expanded && (
        <div className="absolute left-0 right-0 top-11 z-50 overflow-hidden rounded-lg border bg-background shadow-lg">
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
                  "flex cursor-pointer items-center gap-3 px-3 py-2",
                  index === active && "bg-muted",
                )}
              >
                <UserAvatar
                  username={user.username}
                  url={user.avatarUrl}
                  className="h-9 w-9 shrink-0 text-sm"
                />
                <span className="min-w-0">
                  <span className="block truncate text-sm font-semibold">{user.username}</span>
                  <span className="block truncate text-xs text-muted-foreground">
                    {user.displayName ?? `${user.followerCount.toLocaleString("en-US")} followers`}
                  </span>
                </span>
              </li>
            ))}
          </ul>
          {users.length === 0 && (
            <p className="px-3 py-3 text-sm text-muted-foreground" role="status">
              {isError ? "Search is unavailable. Try again." : "No users found"}
            </p>
          )}
        </div>
      )}
    </div>
  );
}
