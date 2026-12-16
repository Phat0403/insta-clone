import { Check, X } from "lucide-react";
import { useEffect, useId, useRef, useState, type ReactNode } from "react";
import { UserAvatar } from "@/components/UserAvatar";
import { useUserSearch } from "@/features/search/searchApi";
import { cn } from "@/lib/utils";
import { useConversations } from "./messagesApi";

/** A person to message: their existing conversation when there is one, else just the username. */
export interface Recipient {
  username: string;
  displayName: string | null;
  avatarUrl: string | null;
  conversationId: string | null;
}

/**
 * Instagram's centered modal over a dimmed page with a title bar and a close button. Escape and a
 * click on the backdrop close it.
 */
export function Modal({
  title,
  onClose,
  footer,
  children,
}: {
  title: string;
  onClose: () => void;
  footer: ReactNode;
  children: ReactNode;
}) {
  const titleId = useId();
  useEffect(() => {
    function onKeyDown(event: KeyboardEvent) {
      if (event.key === "Escape") {
        onClose();
      }
    }
    document.addEventListener("keydown", onKeyDown);
    return () => document.removeEventListener("keydown", onKeyDown);
  }, [onClose]);

  return (
    <div
      className="fixed inset-0 z-[60] flex items-center justify-center bg-black/65 p-4 animate-fade-in"
      onClick={(event) => event.target === event.currentTarget && onClose()}
    >
      <div
        role="dialog"
        aria-modal="true"
        aria-labelledby={titleId}
        className="flex max-h-[min(640px,calc(100dvh-2rem))] w-full max-w-[548px] flex-col overflow-hidden rounded-xl bg-popover text-popover-foreground"
      >
        <div className="relative flex h-[42px] shrink-0 items-center justify-center border-b">
          <h2 id={titleId} className="text-base font-bold">
            {title}
          </h2>
          <button
            type="button"
            aria-label="Close"
            onClick={onClose}
            className="absolute right-2 p-2 hover:opacity-60"
          >
            <X className="h-5 w-5" />
          </button>
        </div>
        {children}
        <div className="shrink-0 px-4 py-4">{footer}</div>
      </div>
    </div>
  );
}

/**
 * "To:" search for a person: recent conversations as suggestions until the viewer types, then
 * username search results. One person can be selected.
 */
export function RecipientPicker({
  selected,
  onSelect,
}: {
  selected: Recipient | null;
  onSelect: (recipient: Recipient) => void;
}) {
  const inputId = useId();
  const input = useRef<HTMLInputElement>(null);
  const [query, setQuery] = useState("");
  const search = useUserSearch(query);
  const recent = useConversations("INBOX");
  const searching = query.trim().length > 0;

  useEffect(() => input.current?.focus(), []);

  const suggestions: Recipient[] = (recent.data?.pages[0]?.items ?? []).map((conversation) => ({
    username: conversation.peer.username,
    displayName: conversation.peer.displayName,
    avatarUrl: conversation.peer.avatarUrl,
    conversationId: conversation.id,
  }));
  const results: Recipient[] = search.users.map((user) => ({
    username: user.username,
    displayName: user.displayName,
    avatarUrl: user.avatarUrl,
    conversationId:
      suggestions.find((suggestion) => suggestion.username === user.username)?.conversationId ??
      null,
  }));
  const people = searching ? results : suggestions;

  let empty: string | null = null;
  if (searching && search.ready && people.length === 0) {
    empty = search.isError ? "Search is unavailable. Try again." : "No account found.";
  } else if (!searching && recent.isSuccess && people.length === 0) {
    empty = "Search for someone to message.";
  }

  return (
    <>
      <div className="flex shrink-0 items-center gap-4 border-b px-4 py-1">
        <label htmlFor={inputId} className="text-base font-semibold">
          To:
        </label>
        <input
          ref={input}
          id={inputId}
          type="search"
          aria-label="Search people"
          placeholder="Search..."
          autoComplete="off"
          value={query}
          onChange={(event) => setQuery(event.target.value)}
          className="h-10 min-w-0 flex-1 bg-transparent text-sm outline-none placeholder:text-muted-foreground"
        />
      </div>
      <div className="min-h-[240px] flex-1 overflow-y-auto py-2">
        {!searching && suggestions.length > 0 && (
          <h3 className="px-4 pb-2 pt-1 text-sm font-semibold">Suggested</h3>
        )}
        <ul aria-label="People">
          {people.map((person) => {
            const isSelected = selected?.username === person.username;
            return (
              <li key={person.username}>
                <button
                  type="button"
                  aria-pressed={isSelected}
                  onClick={() => onSelect(person)}
                  className="flex w-full items-center gap-3 px-4 py-2 text-left hover:bg-black/5 dark:hover:bg-white/10"
                >
                  <UserAvatar
                    username={person.username}
                    url={person.avatarUrl}
                    className="h-11 w-11 text-base"
                  />
                  <span className="min-w-0 flex-1">
                    <span className="block truncate text-sm font-semibold">
                      {person.displayName ?? person.username}
                    </span>
                    <span className="block truncate text-sm text-muted-foreground">
                      {person.username}
                    </span>
                  </span>
                  <span
                    aria-hidden="true"
                    className={cn(
                      "flex h-6 w-6 shrink-0 items-center justify-center rounded-full border-2",
                      isSelected ? "border-primary bg-primary text-white" : "border-foreground/60",
                    )}
                  >
                    {isSelected && <Check className="h-4 w-4" strokeWidth={3} />}
                  </span>
                </button>
              </li>
            );
          })}
        </ul>
        {empty && (
          <p role="status" className="px-4 py-3 text-sm text-muted-foreground">
            {empty}
          </p>
        )}
      </div>
    </>
  );
}
