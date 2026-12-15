import {
  Activity,
  Bookmark,
  MessageSquareWarning,
  Moon,
  Settings,
  Sun,
  type LucideIcon,
} from "lucide-react";
import {
  useEffect,
  useId,
  useRef,
  useState,
  type CSSProperties,
  type KeyboardEvent,
  type ReactNode,
} from "react";
import { useNavigate } from "react-router-dom";
import { useAuth } from "@/auth/useAuth";
import { InertButton } from "@/components/InertButton";
import { toggleTheme } from "@/lib/theme";
import { cn } from "@/lib/utils";

const ITEM =
  "flex h-[50px] w-full items-center gap-3 rounded-lg px-4 text-left text-sm outline-none transition-colors hover:bg-black/5 focus-visible:bg-black/5 dark:hover:bg-white/10 dark:focus-visible:bg-white/10";
const ICON = "h-[18px] w-[18px] shrink-0";
const GAP = 8;

function InertItem({ icon: Icon, label }: { icon?: LucideIcon; label: string }) {
  return (
    <InertButton role="menuitem" tabIndex={-1} className={ITEM}>
      {Icon && <Icon className={ICON} />}
      {label}
    </InertButton>
  );
}

/**
 * Instagram's "More" menu (a menu button): appearance and log out, plus inert entries for
 * features the app does not have. `up` opens above the trigger (sidebar), `down` below it (top bar).
 * The popup is fixed to the viewport so the sidebar's scroll box cannot clip it.
 */
export function MoreMenu({
  placement,
  triggerClassName,
  children,
}: {
  placement: "up" | "down";
  triggerClassName?: string;
  /** The trigger's content; must include the visible or screen-reader text "More". */
  children: (open: boolean) => ReactNode;
}) {
  const { logout } = useAuth();
  const navigate = useNavigate();
  const menuId = useId();
  const container = useRef<HTMLDivElement>(null);
  const trigger = useRef<HTMLButtonElement>(null);
  const menu = useRef<HTMLDivElement>(null);
  const [open, setOpen] = useState(false);
  const [position, setPosition] = useState<CSSProperties>({});
  const [dark, setDark] = useState(false);

  const items = () =>
    Array.from(menu.current?.querySelectorAll<HTMLElement>('[role="menuitem"]') ?? []);

  useEffect(() => {
    if (!open) {
      return;
    }
    // Focus the first entry, as a menu button does.
    items()[0]?.focus();
    function onPointerDown(event: PointerEvent) {
      if (!container.current?.contains(event.target as Node)) {
        setOpen(false);
      }
    }
    document.addEventListener("pointerdown", onPointerDown);
    return () => document.removeEventListener("pointerdown", onPointerDown);
  }, [open]);

  function toggle() {
    if (open) {
      setOpen(false);
      return;
    }
    const rect = trigger.current!.getBoundingClientRect();
    setPosition(
      placement === "up"
        ? { left: rect.left, bottom: window.innerHeight - rect.top + GAP }
        : { right: window.innerWidth - rect.right, top: rect.bottom + GAP },
    );
    setDark(document.documentElement.classList.contains("dark"));
    setOpen(true);
  }

  function closeToTrigger() {
    setOpen(false);
    trigger.current?.focus();
  }

  function onKeyDown(event: KeyboardEvent<HTMLDivElement>) {
    if (!open) {
      return;
    }
    const list = items();
    const index = list.indexOf(document.activeElement as HTMLElement);
    const focus = (next: number) => {
      event.preventDefault();
      list[(next + list.length) % list.length]?.focus();
    };
    switch (event.key) {
      case "Escape":
        event.preventDefault();
        closeToTrigger();
        break;
      case "ArrowDown":
        focus(index + 1);
        break;
      case "ArrowUp":
        focus(index < 0 ? -1 : index - 1);
        break;
      case "Home":
        focus(0);
        break;
      case "End":
        focus(-1);
        break;
      case "Tab":
        setOpen(false);
        break;
    }
  }

  async function onLogout() {
    setOpen(false);
    await logout();
    navigate("/login", { replace: true });
  }

  return (
    <div ref={container} onKeyDown={onKeyDown}>
      <button
        ref={trigger}
        type="button"
        aria-haspopup="menu"
        aria-expanded={open}
        aria-controls={open ? menuId : undefined}
        onClick={toggle}
        className={triggerClassName}
      >
        {children(open)}
      </button>
      {open && (
        <div
          ref={menu}
          id={menuId}
          role="menu"
          aria-label="More"
          style={position}
          className={cn(
            "fixed z-[60] w-[266px] rounded-2xl bg-popover p-2 text-popover-foreground shadow-[0_4px_12px_rgba(0,0,0,0.15)] duration-150 animate-in fade-in-0 zoom-in-95",
            placement === "up" ? "origin-bottom-left" : "origin-top-right",
          )}
        >
          <InertItem icon={Settings} label="Settings" />
          <InertItem icon={Activity} label="Your activity" />
          <InertItem icon={Bookmark} label="Saved" />
          <button
            type="button"
            role="menuitem"
            tabIndex={-1}
            className={ITEM}
            onClick={() => {
              toggleTheme();
              closeToTrigger();
            }}
          >
            {dark ? <Sun className={ICON} /> : <Moon className={ICON} />}
            Switch appearance
          </button>
          <InertItem icon={MessageSquareWarning} label="Report a problem" />
          <div
            role="separator"
            className="-mx-2 my-2 h-1.5 bg-foreground/5 dark:bg-foreground/10"
          />
          <InertItem label="Switch accounts" />
          <div role="separator" className="-mx-2 my-2 h-px bg-foreground/10" />
          <button type="button" role="menuitem" tabIndex={-1} className={ITEM} onClick={onLogout}>
            Log out
          </button>
        </div>
      )}
    </div>
  );
}
