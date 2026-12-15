import { MoreHorizontal } from "lucide-react";
import { useEffect, useId, useRef, useState, type KeyboardEvent } from "react";
import { cn } from "@/lib/utils";

export interface PostMenuItem {
  label: string;
  onSelect: () => void;
  destructive?: boolean;
}

/** Every menu ends with Cancel, which only closes it. */
const CANCEL: PostMenuItem = { label: "Cancel", onSelect: () => {} };

/**
 * The author's "More options" menu on a post: a disclosure popover with menu items. It closes on
 * Escape (focus back on the trigger), on a pointerdown outside and after a choice; arrow keys move
 * between the items.
 */
export function PostMenu({ items }: { items: PostMenuItem[] }) {
  const [open, setOpen] = useState(false);
  const menuId = useId();
  const root = useRef<HTMLDivElement>(null);
  const trigger = useRef<HTMLButtonElement>(null);
  const menu = useRef<HTMLDivElement>(null);

  useEffect(() => {
    if (!open) {
      return;
    }
    menu.current?.querySelector<HTMLElement>("[role=menuitem]")?.focus();
    function onPointerDown(event: PointerEvent) {
      if (!root.current?.contains(event.target as Node)) {
        setOpen(false);
      }
    }
    document.addEventListener("pointerdown", onPointerDown);
    return () => document.removeEventListener("pointerdown", onPointerDown);
  }, [open]);

  function onMenuKeyDown(event: KeyboardEvent) {
    const entries = [...(menu.current?.querySelectorAll<HTMLElement>("[role=menuitem]") ?? [])];
    const at = entries.indexOf(document.activeElement as HTMLElement);
    const move = { ArrowDown: 1, ArrowUp: -1 }[event.key];
    if (event.key === "Escape") {
      event.preventDefault();
      setOpen(false);
      trigger.current?.focus();
    } else if (move) {
      event.preventDefault();
      entries[(at + move + entries.length) % entries.length]?.focus();
    } else if (event.key === "Home" || event.key === "End") {
      event.preventDefault();
      (event.key === "Home" ? entries[0] : entries.at(-1))?.focus();
    }
  }

  return (
    <div ref={root} className="relative">
      <button
        ref={trigger}
        type="button"
        aria-label="More options"
        aria-haspopup="menu"
        aria-expanded={open}
        aria-controls={open ? menuId : undefined}
        onClick={() => setOpen((value) => !value)}
        className="-mr-2 p-2 hover:opacity-50"
      >
        <MoreHorizontal className="h-6 w-6" />
      </button>
      {open && (
        <div
          ref={menu}
          id={menuId}
          role="menu"
          aria-label="More options"
          onKeyDown={onMenuKeyDown}
          className="absolute right-0 top-full z-40 mt-1 w-60 overflow-hidden rounded-xl border border-border bg-popover text-popover-foreground shadow-[0_4px_24px_rgba(0,0,0,0.15)] animate-fade-in"
        >
          {[...items, CANCEL].map((item) => (
            <button
              key={item.label}
              type="button"
              role="menuitem"
              onClick={() => {
                setOpen(false);
                trigger.current?.focus();
                item.onSelect();
              }}
              className={cn(
                "block w-full border-b border-border px-4 py-3.5 text-center text-sm last:border-b-0 hover:bg-foreground/5 focus-visible:bg-foreground/5 focus-visible:outline-none",
                item.destructive ? "font-bold text-destructive" : "font-normal",
              )}
            >
              {item.label}
            </button>
          ))}
        </div>
      )}
    </div>
  );
}
