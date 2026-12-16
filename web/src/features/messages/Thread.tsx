import { ChevronLeft, CircleAlert, Heart, Image, Info, Phone, Smile, Video } from "lucide-react";
import { Fragment, useEffect, useRef, useState, type KeyboardEvent, type ReactNode } from "react";
import { Link, useOutletContext, useParams } from "react-router-dom";
import { ApiError } from "@/api/client";
import { useAuth } from "@/auth/useAuth";
import { InertButton } from "@/components/InertButton";
import { UserAvatar } from "@/components/UserAvatar";
import { Button, buttonVariants } from "@/components/ui/button";
import { useLoadMoreOnScroll } from "@/lib/useLoadMoreOnScroll";
import { cn } from "@/lib/utils";
import type { DirectContext } from "./DirectPage";
import {
  MAX_MESSAGE_LENGTH,
  compareIds,
  folderPath,
  messageLength,
  useAcceptConversation,
  useConversation,
  useMarkRead,
  useMessages,
  useOutbox,
  useSendMessage,
  type Conversation,
  type Message,
  type OutgoingMessage,
  type SharedPost,
  type UserSummary,
} from "./messagesApi";
import { sendTyping, usePeerTyping } from "./realtime";

/** A typing signal goes out at most this often while the viewer types. */
const TYPING_THROTTLE_MS = 3_000;
/** A gap this long between messages gets a time separator. */
const SEPARATOR_GAP_MS = 60 * 60_000;
/** The character counter appears this close to the limit. */
const COUNTER_FROM = 900;

/** `/direct/t/:conversationId`: header, messages and composer (or the request banner). */
export function ThreadPage() {
  const { conversationId = "" } = useParams();
  return <Thread key={conversationId} conversationId={conversationId} />;
}

function Thread({ conversationId }: { conversationId: string }) {
  const { folder, showFolder } = useOutletContext<DirectContext>();
  const { data: conversation, error } = useConversation(conversationId);
  const conversationFolder = conversation?.folder;

  // The list shows where this chat lives now: Primary once a request is accepted or answered.
  useEffect(() => {
    if (conversationFolder) {
      showFolder(conversationFolder);
    }
  }, [conversationFolder, showFolder]);
  if (error && !conversation) {
    return (
      <p className="m-auto px-6 text-center text-sm text-muted-foreground" role="alert">
        {error instanceof ApiError && error.status === 404
          ? "This chat isn't available."
          : "Couldn't load this chat. Try again later."}
      </p>
    );
  }
  if (!conversation) {
    return null;
  }
  const { peer } = conversation;

  return (
    <>
      <header className="flex h-[75px] shrink-0 items-center gap-3 border-b px-4">
        <Link to={folderPath(folder)} aria-label="Back" className="-ml-2 p-1 md:hidden">
          <ChevronLeft className="h-7 w-7" />
        </Link>
        <Link to={`/${peer.username}`} className="flex min-w-0 items-center gap-3">
          <UserAvatar username={peer.username} url={peer.avatarUrl} className="h-11 w-11 text-lg" />
          <span className="min-w-0">
            <span className="block truncate text-base font-semibold">
              {peer.displayName ?? peer.username}
            </span>
            <span className="block truncate text-xs text-muted-foreground">{peer.username}</span>
          </span>
        </Link>
        <span className="flex-1" />
        <InertButton aria-label="Audio call" className="p-2">
          <Phone className="h-6 w-6" />
        </InertButton>
        <InertButton aria-label="Video call" className="p-2">
          <Video className="h-6 w-6" />
        </InertButton>
        <InertButton aria-label="Conversation information" className="-mr-2 p-2">
          <Info className="h-6 w-6" />
        </InertButton>
      </header>
      <MessageList conversation={conversation} />
      {conversation.folder === "REQUESTS" && <RequestBanner conversation={conversation} />}
      <Composer conversationId={conversation.id} />
    </>
  );
}

/** One thing in the thread: a confirmed message or one this tab is still sending. */
type Row =
  | { key: string; mine: boolean; createdAt: string; message: Message; outgoing?: undefined }
  | { key: string; mine: true; createdAt: string; message?: undefined; outgoing: OutgoingMessage };

function MessageList({ conversation }: { conversation: Conversation }) {
  const { state } = useAuth();
  const viewerId = state.user?.id ?? "";
  const { peer } = conversation;
  const messages = useMessages(conversation.id);
  const outbox = useOutbox(conversation.id);
  const typing = usePeerTyping(conversation.id);
  const sentinel = useLoadMoreOnScroll<HTMLDivElement>(messages);
  const { retry } = useSendMessage(conversation.id);
  const { mutate: markRead } = useMarkRead(conversation.id);
  const marked = useRef<string | null>(null);

  // Pages and their items are newest first; the thread shows the oldest at the top.
  const newestFirst = messages.data?.pages.flatMap((page) => page.items) ?? [];
  const newestId = newestFirst[0]?.id ?? null;
  const confirmed = new Set(newestFirst.map((message) => message.clientMessageId));
  const rows: Row[] = [
    ...newestFirst.toReversed().map((message): Row => ({
      key: message.id,
      mine: message.senderId === viewerId,
      createdAt: message.createdAt,
      message,
    })),
    ...outbox
      .filter((outgoing) => !confirmed.has(outgoing.clientMessageId))
      .map((outgoing): Row => ({
        key: outgoing.clientMessageId,
        mine: true,
        createdAt: outgoing.createdAt,
        outgoing,
      })),
  ];

  // Read receipts: while the thread is on screen and has unread messages, mark it read up to the
  // newest message (sending does not move the viewer's read position). A request stays unread
  // (the sender sees no "Seen") until it is accepted.
  const { folder, unreadCount } = conversation;
  useEffect(() => {
    if (folder === "REQUESTS" || unreadCount === 0 || !newestId) {
      return;
    }
    const messageId = newestId;
    function mark() {
      if (document.visibilityState !== "visible") {
        return;
      }
      if (marked.current && compareIds(marked.current, messageId) >= 0) {
        return;
      }
      marked.current = messageId;
      markRead(messageId, {
        onError: () => {
          if (marked.current === messageId) {
            marked.current = null;
          }
        },
      });
    }
    mark();
    document.addEventListener("visibilitychange", mark);
    return () => document.removeEventListener("visibilitychange", mark);
  }, [folder, unreadCount, newestId, markRead]);

  const last = rows.at(-1);
  const seen =
    last?.message !== undefined &&
    last.mine &&
    conversation.peerLastReadMessageId !== null &&
    compareIds(conversation.peerLastReadMessageId, last.message.id) >= 0;

  return (
    // column-reverse keeps the view pinned to the newest message as messages arrive.
    <div
      role="log"
      aria-label={`Messages with ${peer.username}`}
      className="flex min-h-0 flex-1 flex-col-reverse overflow-y-auto px-4"
    >
      <div className="flex flex-col py-4">
        {messages.hasNextPage ? (
          <div ref={sentinel} className="h-px" />
        ) : (
          messages.isSuccess && <ThreadIntro peer={peer} />
        )}
        {messages.isError && (
          <p className="py-4 text-center text-sm text-muted-foreground" role="alert">
            Couldn&apos;t load messages. Try again later.
          </p>
        )}
        {rows.map((row, index) => {
          const previous = rows[index - 1];
          const next = rows[index + 1];
          const separated =
            !previous ||
            Date.parse(row.createdAt) - Date.parse(previous.createdAt) >= SEPARATOR_GAP_MS;
          // The peer's avatar sits beside the last message of each run of theirs.
          const endOfRun = !next || next.mine !== row.mine;
          return (
            <Fragment key={row.key}>
              {separated && (
                <p className="py-4 text-center text-xs text-muted-foreground">
                  <time dateTime={row.createdAt}>{separatorLabel(row.createdAt)}</time>
                </p>
              )}
              <MessageRow
                row={row}
                peer={peer}
                showAvatar={!row.mine && endOfRun}
                spaced={endOfRun}
                onRetry={retry}
              />
            </Fragment>
          );
        })}
        {seen && <p className="mt-1 self-end pr-1 text-xs text-muted-foreground">Seen</p>}
        {typing && <TypingBubble peer={peer} />}
      </div>
    </div>
  );
}

function ThreadIntro({ peer }: { peer: UserSummary }) {
  return (
    <div className="flex flex-col items-center pb-8 pt-6 text-center">
      <UserAvatar username={peer.username} url={peer.avatarUrl} className="h-24 w-24 text-4xl" />
      <p className="mt-3 text-xl font-semibold">{peer.displayName ?? peer.username}</p>
      <p className="text-sm text-muted-foreground">{peer.username} · Instaclone</p>
      <Link
        to={`/${peer.username}`}
        className={cn(buttonVariants({ variant: "secondary", size: "sm" }), "mt-4")}
      >
        View profile
      </Link>
    </div>
  );
}

function MessageRow({
  row,
  peer,
  showAvatar,
  spaced,
  onRetry,
}: {
  row: Row;
  peer: UserSummary;
  showAvatar: boolean;
  spaced: boolean;
  onRetry: (outgoing: OutgoingMessage) => void;
}) {
  const { message, outgoing } = row;
  let content: ReactNode;
  if (message?.kind === "POST_SHARE") {
    content = <SharedPostCard post={message.post} />;
  } else {
    content = (
      <p
        className={cn(
          "whitespace-pre-wrap break-words rounded-[18px] px-3 py-2 text-[15px] leading-5",
          row.mine ? "bg-[#3797f0] text-white" : "bg-secondary text-foreground",
        )}
      >
        {message ? message.text : outgoing.text}
      </p>
    );
  }

  return (
    <div
      className={cn(
        "flex items-end gap-2",
        row.mine ? "justify-end" : "justify-start",
        spaced ? "mb-2" : "mb-0.5",
      )}
    >
      {!row.mine && (
        <span className="w-7 shrink-0">
          {showAvatar && (
            <UserAvatar username={peer.username} url={peer.avatarUrl} className="h-7 w-7 text-xs" />
          )}
        </span>
      )}
      <div
        className={cn(
          "flex max-w-[min(564px,75%)] flex-col",
          row.mine ? "items-end" : "items-start",
          outgoing?.status === "sending" && "opacity-70",
        )}
      >
        {content}
        {outgoing?.status === "sending" && <span className="sr-only">Sending…</span>}
        {outgoing?.status === "failed" && (
          <p className="mt-1 flex items-center gap-1 text-xs text-destructive" role="alert">
            <CircleAlert className="h-3.5 w-3.5" />
            Not sent.
            <button
              type="button"
              onClick={() => onRetry(outgoing)}
              className="font-semibold hover:underline"
            >
              Retry
            </button>
          </p>
        )}
      </div>
    </div>
  );
}

/** A shared post: author, thumbnail and caption, opening the post; deleted posts say so. */
function SharedPostCard({ post }: { post: SharedPost | null }) {
  if (!post) {
    return (
      <div className="w-[236px] rounded-[18px] bg-secondary px-4 py-3 text-sm">
        <p className="font-semibold">Post unavailable</p>
        <p className="text-xs text-muted-foreground">This post may have been deleted.</p>
      </div>
    );
  }
  const { author } = post;
  return (
    <Link
      to={`/p/${post.id}`}
      className="block w-[236px] overflow-hidden rounded-[18px] bg-secondary text-foreground"
    >
      <span className="flex items-center gap-2 px-3 py-2">
        <UserAvatar username={author.username} url={author.avatarUrl} className="h-8 w-8 text-xs" />
        <span className="truncate text-sm font-semibold">{author.username}</span>
      </span>
      {post.thumbnailUrl ? (
        <img
          src={post.thumbnailUrl}
          alt={`Shared post by ${author.username}`}
          className="aspect-[4/5] w-full bg-muted object-cover"
        />
      ) : (
        <span className="flex aspect-[4/5] w-full items-center justify-center bg-muted text-xs text-muted-foreground">
          Shared post by {author.username}
        </span>
      )}
      {post.caption && (
        <span className="line-clamp-2 px-3 py-2 text-sm">
          <span className="mr-1 font-semibold">{author.username}</span>
          {post.caption}
        </span>
      )}
    </Link>
  );
}

function TypingBubble({ peer }: { peer: UserSummary }) {
  return (
    <div className="mb-2 flex items-end gap-2">
      <UserAvatar username={peer.username} url={peer.avatarUrl} className="h-7 w-7 text-xs" />
      <span
        role="status"
        aria-label={`${peer.username} is typing`}
        className="flex h-9 items-center gap-1 rounded-[18px] bg-secondary px-3"
      >
        {[0, 150, 300].map((delay) => (
          <span
            key={delay}
            className="h-2 w-2 animate-bounce rounded-full bg-muted-foreground motion-reduce:animate-none"
            style={{ animationDelay: `${delay}ms` }}
          />
        ))}
      </span>
    </div>
  );
}

function RequestBanner({ conversation }: { conversation: Conversation }) {
  const accept = useAcceptConversation(conversation.id);
  const { peer } = conversation;
  return (
    <div className="shrink-0 border-t px-6 py-4 text-center">
      <p className="text-sm font-semibold">
        {peer.displayName ?? peer.username} wants to send you a message
      </p>
      <p className="mt-1 text-xs text-muted-foreground">
        They won&apos;t know you&apos;ve seen it until you accept. Replying also accepts.
      </p>
      {accept.isError && (
        <p role="alert" className="mt-2 text-xs text-destructive">
          Couldn&apos;t accept. Try again.
        </p>
      )}
      <Button
        size="sm"
        className="mt-3"
        disabled={accept.isPending}
        onClick={() => accept.mutate()}
      >
        Accept
      </Button>
    </div>
  );
}

function Composer({ conversationId }: { conversationId: string }) {
  const { send } = useSendMessage(conversationId);
  const [draft, setDraft] = useState("");
  const lastTypingSent = useRef(0);
  const length = messageLength(draft);
  const canSend = length > 0 && length <= MAX_MESSAGE_LENGTH;

  function submit() {
    if (!canSend) {
      return;
    }
    send(draft.trim());
    setDraft("");
  }

  function onKeyDown(event: KeyboardEvent<HTMLTextAreaElement>) {
    if (event.key === "Enter" && !event.shiftKey && !event.nativeEvent.isComposing) {
      event.preventDefault();
      submit();
    }
  }

  function onChange(value: string) {
    setDraft(value);
    const now = Date.now();
    if (value.trim() && now - lastTypingSent.current >= TYPING_THROTTLE_MS) {
      lastTypingSent.current = now;
      sendTyping(conversationId);
    }
  }

  return (
    <div className="shrink-0 px-4 pb-4 pt-2">
      <div className="flex min-h-11 items-end gap-2 rounded-[22px] border px-3 py-1.5">
        <InertButton aria-label="Emoji" className="shrink-0 py-1 hover:opacity-60">
          <Smile className="h-6 w-6" />
        </InertButton>
        <textarea
          aria-label="Message"
          placeholder="Message..."
          rows={1}
          autoFocus
          value={draft}
          onChange={(event) => onChange(event.target.value)}
          onKeyDown={onKeyDown}
          className="max-h-[120px] min-w-0 flex-1 resize-none bg-transparent py-1.5 text-[15px] leading-5 outline-none [field-sizing:content] placeholder:text-muted-foreground"
        />
        {length >= COUNTER_FROM && (
          <span
            className={cn(
              "shrink-0 self-center text-xs",
              length > MAX_MESSAGE_LENGTH ? "text-destructive" : "text-muted-foreground",
            )}
            aria-live="polite"
          >
            {length}/{MAX_MESSAGE_LENGTH}
          </span>
        )}
        {draft.trim() ? (
          <button
            type="button"
            onClick={submit}
            disabled={!canSend}
            className="shrink-0 self-center px-1 text-sm font-semibold text-primary hover:text-foreground disabled:opacity-50"
          >
            Send
          </button>
        ) : (
          <>
            <InertButton aria-label="Add photo or video" className="shrink-0 py-1 hover:opacity-60">
              <Image className="h-6 w-6" />
            </InertButton>
            <InertButton aria-label="Heart" className="shrink-0 py-1 hover:opacity-60">
              <Heart className="h-6 w-6" />
            </InertButton>
          </>
        )}
      </div>
    </div>
  );
}

/** "10:42 AM" today, "Mon 10:42 AM" this week, then "Dec 3, 10:42 AM" (with the year if older). */
function separatorLabel(iso: string, now: Date = new Date()): string {
  const date = new Date(iso);
  const time = date.toLocaleTimeString("en-US", { hour: "numeric", minute: "2-digit" });
  if (date.toDateString() === now.toDateString()) {
    return time;
  }
  if (now.getTime() - date.getTime() < 6 * 86_400_000) {
    return `${date.toLocaleDateString("en-US", { weekday: "short" })} ${time}`;
  }
  const day = date.toLocaleDateString("en-US", {
    month: "short",
    day: "numeric",
    year: date.getFullYear() === now.getFullYear() ? undefined : "numeric",
  });
  return `${day}, ${time}`;
}
