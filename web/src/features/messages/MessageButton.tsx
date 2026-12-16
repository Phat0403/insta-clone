import { useNavigate } from "react-router-dom";
import { useStartConversation } from "./messagesApi";

/** A profile's "Message" button: opens (or creates) the conversation with that person. */
export function MessageButton({ username, className }: { username: string; className?: string }) {
  const navigate = useNavigate();
  const start = useStartConversation();
  return (
    <>
      <button
        type="button"
        disabled={start.isPending}
        onClick={() =>
          start.mutate(username, {
            onSuccess: (conversation) => navigate(`/direct/t/${conversation.id}`),
          })
        }
        className={className}
      >
        Message
      </button>
      {start.isError && (
        <p role="alert" className="basis-full text-xs text-destructive">
          Couldn&apos;t open messages. Try again.
        </p>
      )}
    </>
  );
}
