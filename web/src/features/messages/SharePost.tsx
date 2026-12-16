import { Send } from "lucide-react";
import { useEffect, useRef, useState } from "react";
import { Button } from "@/components/ui/button";
import { useSharePost } from "./messagesApi";
import { Modal, RecipientPicker, type Recipient } from "./PeopleDialog";

const TOAST_MS = 3_000;

/** The post actions' Share button: picks a person and sends them the post as a message. */
export function SharePostButton({
  postId,
  className,
  iconClassName,
}: {
  postId: string;
  className?: string;
  iconClassName?: string;
}) {
  const [open, setOpen] = useState(false);
  const [sentTo, setSentTo] = useState<string | null>(null);
  const toastTimer = useRef<ReturnType<typeof setTimeout>>(undefined);

  useEffect(() => () => clearTimeout(toastTimer.current), []);

  function onSent(username: string) {
    setOpen(false);
    setSentTo(username);
    clearTimeout(toastTimer.current);
    toastTimer.current = setTimeout(() => setSentTo(null), TOAST_MS);
  }

  return (
    <>
      <button type="button" aria-label="Share" onClick={() => setOpen(true)} className={className}>
        <Send className={iconClassName} />
      </button>
      {open && <SharePostDialog postId={postId} onClose={() => setOpen(false)} onSent={onSent} />}
      {sentTo && (
        <p
          role="status"
          className="fixed bottom-[calc(4rem+env(safe-area-inset-bottom))] left-1/2 z-[60] -translate-x-1/2 rounded-lg bg-foreground px-4 py-3 text-sm text-background shadow-lg animate-fade-in md:bottom-8"
        >
          Sent to {sentTo}
        </p>
      )}
    </>
  );
}

function SharePostDialog({
  postId,
  onClose,
  onSent,
}: {
  postId: string;
  onClose: () => void;
  onSent: (username: string) => void;
}) {
  const [recipient, setRecipient] = useState<Recipient | null>(null);
  // One client id per recipient until a send succeeds: a retry after a lost response is a replay.
  const [clientMessageId, setClientMessageId] = useState(() => crypto.randomUUID());
  const share = useSharePost(postId);

  function select(next: Recipient) {
    if (next.username !== recipient?.username) {
      setClientMessageId(crypto.randomUUID());
      share.reset();
    }
    setRecipient(next);
  }

  function send() {
    if (!recipient) {
      return;
    }
    share.mutate({ recipient, clientMessageId }, { onSuccess: () => onSent(recipient.username) });
  }

  return (
    <Modal
      title="Share"
      onClose={onClose}
      footer={
        <>
          {share.isError && (
            <p role="alert" className="mb-2 text-center text-xs text-destructive">
              Couldn&apos;t send. Try again.
            </p>
          )}
          <Button className="w-full" disabled={!recipient || share.isPending} onClick={send}>
            Send
          </Button>
        </>
      }
    >
      <RecipientPicker selected={recipient} onSelect={select} />
    </Modal>
  );
}
