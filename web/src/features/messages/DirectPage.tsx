import { MessageCircle, SquarePen } from "lucide-react";
import { useState } from "react";
import {
  Link,
  NavLink,
  Outlet,
  useLocation,
  useMatch,
  useNavigate,
  useOutletContext,
} from "react-router-dom";
import { useAuth } from "@/auth/useAuth";
import { UserAvatar } from "@/components/UserAvatar";
import { Button } from "@/components/ui/button";
import { timeAgo } from "@/lib/timeAgo";
import { useLoadMoreOnScroll } from "@/lib/useLoadMoreOnScroll";
import { cn } from "@/lib/utils";
import {
  folderPath,
  useConversations,
  useStartConversation,
  useUnreadCounts,
  type Conversation,
  type ConversationFolder,
} from "./messagesApi";
import { Modal, RecipientPicker, type Recipient } from "./PeopleDialog";

/** What the layout gives the pane on the right. */
export interface DirectContext {
  /** The folder the list shows; a thread's back button returns to it on phones. */
  folder: ConversationFolder;
  /** Shows the open conversation's folder, so accepting a request switches the list to Primary. */
  showFolder: (folder: ConversationFolder) => void;
  onCompose: () => void;
}

/** The folder list a path shows; null for a thread, whose list follows the open conversation. */
function folderOfPath(pathname: string): ConversationFolder | null {
  if (pathname.startsWith("/direct/requests")) {
    return "REQUESTS";
  }
  return pathname.startsWith("/direct/inbox") ? "INBOX" : null;
}

/**
 * `/direct/*`: Instagram's desktop layout, the conversation list on the left and the open thread
 * (or an empty state) on the right. On phones the list and the thread are separate screens.
 */
export function DirectLayout() {
  const { pathname } = useLocation();
  const inThread = useMatch("/direct/t/:conversationId") !== null;
  const pathFolder = folderOfPath(pathname);
  const [folder, setFolder] = useState<ConversationFolder>(pathFolder ?? "INBOX");
  if (pathFolder && pathFolder !== folder) {
    setFolder(pathFolder);
  }
  const [composing, setComposing] = useState(false);

  return (
    <div
      className={cn(
        "flex md:h-dvh",
        inThread ? "h-dvh" : "h-[calc(100dvh-3rem-env(safe-area-inset-bottom))]",
      )}
    >
      <ConversationColumn
        folder={folder}
        onCompose={() => setComposing(true)}
        className={cn(inThread && "hidden md:flex")}
      />
      <section
        aria-label="Conversation"
        className={cn("min-w-0 flex-1 flex-col", inThread ? "flex" : "hidden md:flex")}
      >
        <Outlet
          context={
            {
              folder,
              showFolder: setFolder,
              onCompose: () => setComposing(true),
            } satisfies DirectContext
          }
        />
      </section>
      {composing && <NewMessageDialog onClose={() => setComposing(false)} />}
    </div>
  );
}

function ConversationColumn({
  folder,
  onCompose,
  className,
}: {
  folder: ConversationFolder;
  onCompose: () => void;
  className?: string;
}) {
  const { state } = useAuth();
  const unread = useUnreadCounts().data;
  const conversations = useConversations(folder);
  const sentinel = useLoadMoreOnScroll<HTMLLIElement>(conversations);
  const items = conversations.data?.pages.flatMap((page) => page.items) ?? [];
  const requests = unread?.requests ?? 0;
  const tab = (isActive: boolean) =>
    cn(
      "flex h-11 flex-1 items-center justify-center border-b text-[15px] font-semibold",
      isActive ? "border-foreground text-foreground" : "border-transparent text-muted-foreground",
    );

  return (
    <aside
      aria-label="Conversations"
      className={cn("flex w-full shrink-0 flex-col border-r md:w-[320px] lg:w-[397px]", className)}
    >
      <div className="flex h-[74px] shrink-0 items-center justify-between px-6 pt-3">
        <h1 className="truncate text-xl font-bold">{state.user?.username}</h1>
        <button
          type="button"
          aria-label="New message"
          onClick={onCompose}
          className="-mr-2 p-2 hover:opacity-60"
        >
          <SquarePen className="h-6 w-6" />
        </button>
      </div>
      <nav aria-label="Folders" className="flex shrink-0 px-6">
        <Link
          to={folderPath("INBOX")}
          aria-current={folder === "INBOX" ? "page" : undefined}
          className={tab(folder === "INBOX")}
        >
          Primary
        </Link>
        <Link
          to={folderPath("REQUESTS")}
          aria-current={folder === "REQUESTS" ? "page" : undefined}
          className={tab(folder === "REQUESTS")}
        >
          {requests > 0 ? `Requests (${requests})` : "Requests"}
        </Link>
      </nav>
      <div className="min-h-0 flex-1 overflow-y-auto pt-2">
        {conversations.isPending ? (
          <p className="px-6 py-4 text-sm text-muted-foreground">Loading…</p>
        ) : conversations.isError ? (
          <p className="px-6 py-4 text-sm text-muted-foreground" role="alert">
            Couldn&apos;t load your messages. Try again later.
          </p>
        ) : items.length === 0 ? (
          <p className="px-6 py-10 text-center text-sm text-muted-foreground">
            {folder === "REQUESTS" ? "No message requests" : "No messages yet"}
          </p>
        ) : (
          <ul aria-label={folder === "REQUESTS" ? "Message requests" : "Chats"}>
            {items.map((conversation) => (
              <ConversationRow key={conversation.id} conversation={conversation} />
            ))}
            {conversations.hasNextPage && <li ref={sentinel} className="h-px" />}
          </ul>
        )}
      </div>
    </aside>
  );
}

function ConversationRow({ conversation }: { conversation: Conversation }) {
  const { state } = useAuth();
  const { peer, lastMessage } = conversation;
  const unread = conversation.unreadCount > 0;
  let preview = "";
  if (lastMessage) {
    const mine = lastMessage.senderId === state.user?.id;
    if (lastMessage.kind === "POST_SHARE") {
      preview = mine ? "You sent a post" : "Sent a post";
    } else {
      preview = `${mine ? "You: " : ""}${lastMessage.text ?? ""}`;
    }
  }

  return (
    <li>
      <NavLink
        to={`/direct/t/${conversation.id}`}
        className={({ isActive }) =>
          cn(
            "flex items-center gap-3 px-6 py-2 hover:bg-black/5 dark:hover:bg-white/10",
            isActive && "bg-black/5 dark:bg-white/10",
          )
        }
      >
        <UserAvatar username={peer.username} url={peer.avatarUrl} className="h-14 w-14 text-xl" />
        <span className="min-w-0 flex-1">
          <span className={cn("block truncate text-sm", unread && "font-semibold")}>
            {peer.displayName ?? peer.username}
          </span>
          {lastMessage && (
            <span
              className={cn(
                "flex text-xs",
                unread ? "font-semibold text-foreground" : "text-muted-foreground",
              )}
            >
              <span className="truncate">{preview}</span>
              <span aria-hidden="true" className="mx-1 shrink-0">
                ·
              </span>
              <time dateTime={lastMessage.createdAt} className="shrink-0">
                {timeAgo(lastMessage.createdAt)}
              </time>
            </span>
          )}
        </span>
        {unread && (
          <span className="h-2 w-2 shrink-0 rounded-full bg-primary">
            <span className="sr-only">Unread</span>
          </span>
        )}
      </NavLink>
    </li>
  );
}

/** `/direct/inbox` and `/direct/requests` on the right: no thread open yet. */
export function NoThreadSelected() {
  const { onCompose } = useOutletContext<DirectContext>();
  return (
    <div className="flex flex-1 flex-col items-center justify-center gap-4 px-6 text-center">
      <span className="flex h-24 w-24 items-center justify-center rounded-full border-2 border-foreground">
        <MessageCircle className="h-12 w-12 -scale-x-100" strokeWidth={1.5} />
      </span>
      <div>
        <h2 className="text-xl">Your messages</h2>
        <p className="mt-1 text-sm text-muted-foreground">Send a message to start a chat.</p>
      </div>
      <Button onClick={onCompose}>Send message</Button>
    </div>
  );
}

/** The pencil's dialog: pick a person, then "Chat" opens (or creates) the conversation. */
function NewMessageDialog({ onClose }: { onClose: () => void }) {
  const navigate = useNavigate();
  const [recipient, setRecipient] = useState<Recipient | null>(null);
  const start = useStartConversation();

  function chat() {
    if (!recipient) {
      return;
    }
    if (recipient.conversationId) {
      onClose();
      navigate(`/direct/t/${recipient.conversationId}`);
      return;
    }
    start.mutate(recipient.username, {
      onSuccess: (conversation) => {
        onClose();
        navigate(`/direct/t/${conversation.id}`);
      },
    });
  }

  return (
    <Modal
      title="New message"
      onClose={onClose}
      footer={
        <>
          {start.isError && (
            <p role="alert" className="mb-2 text-center text-xs text-destructive">
              Couldn&apos;t start the chat. Try again.
            </p>
          )}
          <Button className="w-full" disabled={!recipient || start.isPending} onClick={chat}>
            Chat
          </Button>
        </>
      }
    >
      <RecipientPicker selected={recipient} onSelect={setRecipient} />
    </Modal>
  );
}
