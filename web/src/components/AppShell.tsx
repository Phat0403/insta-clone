// Instagram's navigation: a top bar and bottom tab bar on phones, an icon rail from 768 px and a
// labelled sidebar from 1280 px. CSS breakpoints pick the layout; the hidden ones are display:none.
import {
  Clapperboard,
  Compass,
  Heart,
  House,
  Menu,
  Search,
  Send,
  SquarePlus,
  type LucideIcon,
} from "lucide-react";
import { useEffect, useId, useRef, useState, type ReactNode } from "react";
import { Link, NavLink, Outlet, useLocation } from "react-router-dom";
import { useAuth } from "@/auth/useAuth";
import { InertButton } from "@/components/InertButton";
import { MoreMenu } from "@/components/MoreMenu";
import { UserAvatar } from "@/components/UserAvatar";
import { Wordmark } from "@/components/Wordmark";
import { useUnreadCounts } from "@/features/messages/messagesApi";
import { useRealtime } from "@/features/messages/realtime";
import { useProfile } from "@/features/profile/profileApi";
import { UserSearchBox } from "@/features/search/UserSearchBox";
import { cn } from "@/lib/utils";

const ITEM =
  "group flex h-12 w-full items-center gap-4 rounded-lg p-3 text-base transition-colors hover:bg-black/5 dark:hover:bg-white/10";
const ICON = "h-6 w-6 shrink-0 transition-transform group-hover:scale-105";
const TAB = "flex h-full items-center justify-center";
const strokeFor = (active: boolean) => (active ? 2.75 : 2);

/** A camera glyph standing in for Instagram's logo in the icon rail. */
function LogoGlyph({ className }: { className?: string }) {
  return (
    <svg
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth={2}
      strokeLinecap="round"
      aria-hidden="true"
      className={className}
    >
      <rect x="2" y="2" width="20" height="20" rx="5.5" />
      <circle cx="12" cy="12" r="4.5" />
      <circle cx="17.6" cy="6.4" r="0.6" fill="currentColor" />
    </svg>
  );
}

function ProfileIcon({
  username,
  url,
  active,
}: {
  username: string;
  url: string | null;
  active: boolean;
}) {
  return (
    // The item's label already names it; the picture is decoration here.
    <span aria-hidden="true" className="shrink-0 transition-transform group-hover:scale-105">
      <UserAvatar
        username={username}
        url={url}
        className={cn(
          "h-6 w-6 text-[11px]",
          active && "ring-2 ring-foreground ring-offset-1 ring-offset-background",
        )}
      />
    </span>
  );
}

/**
 * The Messages link with Instagram's red count of chats with unread messages (requests excluded).
 * The count is announced as the link's description, so its name stays "Messages".
 */
function MessagesLink({
  unread,
  active,
  className,
  iconClassName,
  children,
}: {
  unread: number;
  active: boolean;
  className: string;
  iconClassName: string;
  children?: ReactNode;
}) {
  const descriptionId = useId();
  return (
    <Link
      to="/direct/inbox"
      aria-label="Messages"
      aria-current={active ? "page" : undefined}
      aria-describedby={unread > 0 ? descriptionId : undefined}
      className={className}
    >
      <span className="relative shrink-0">
        <Send className={iconClassName} strokeWidth={strokeFor(active)} />
        {unread > 0 && (
          <span
            aria-hidden="true"
            data-testid="messages-badge"
            className="absolute -right-2 -top-2 flex h-[18px] min-w-[18px] items-center justify-center rounded-full border-2 border-background bg-[#ff3040] px-1 text-[11px] font-semibold leading-none text-white"
          >
            {unread > 9 ? "9+" : unread}
          </span>
        )}
      </span>
      {unread > 0 && (
        <span id={descriptionId} className="sr-only">
          {unread === 1 ? "1 unread chat" : `${unread} unread chats`}
        </span>
      )}
      {children}
    </Link>
  );
}

export function AppShell() {
  const { state } = useAuth();
  const username = state.user?.username ?? "";
  useRealtime();
  const unreadChats = useUnreadCounts().data?.inbox ?? 0;
  // Shares the cached profile with the profile page, the feed's side column and edit profile, so an
  // avatar change shows here at once.
  const avatarUrl = useProfile(username).data?.avatarUrl ?? null;
  const location = useLocation();
  // The panel belongs to the page it was opened on: any navigation closes it.
  const [searchOpenedAt, setSearchOpenedAt] = useState<string | null>(null);
  const searchOpen = searchOpenedAt === location.key;
  const onDirect = location.pathname.startsWith("/direct");
  // A phone shows an open thread full screen, without the app's bars.
  const inThread = location.pathname.startsWith("/direct/t/");
  // Like Instagram, the sidebar collapses to the icon rail while searching and in Messages.
  const narrow = searchOpen || onDirect;
  const searchButton = useRef<HTMLButtonElement>(null);
  const searchPanel = useRef<HTMLElement>(null);

  useEffect(() => {
    if (!searchOpen) {
      return;
    }
    function onPointerDown(event: PointerEvent) {
      const target = event.target as Node;
      if (!searchPanel.current?.contains(target) && !searchButton.current?.contains(target)) {
        setSearchOpenedAt(null);
      }
    }
    function onKeyDown(event: KeyboardEvent) {
      if (event.key === "Escape") {
        setSearchOpenedAt(null);
        searchButton.current?.focus();
      }
    }
    document.addEventListener("pointerdown", onPointerDown);
    document.addEventListener("keydown", onKeyDown);
    return () => {
      document.removeEventListener("pointerdown", onPointerDown);
      document.removeEventListener("keydown", onKeyDown);
    };
  }, [searchOpen]);

  // Labels show next to the icons only in the wide sidebar.
  const label = narrow ? "sr-only" : "sr-only xl:not-sr-only";

  function navLink(to: string, text: string, icon: (active: boolean) => ReactNode) {
    return (
      <NavLink
        to={to}
        end={to === "/"}
        className={({ isActive }) => cn(ITEM, isActive && !searchOpen && "font-bold")}
      >
        {({ isActive }) => (
          <>
            {icon(isActive && !searchOpen)}
            <span className={cn(label, "truncate")}>{text}</span>
          </>
        )}
      </NavLink>
    );
  }

  function inertItem(Icon: LucideIcon, text: string) {
    return (
      <InertButton className={ITEM}>
        <Icon className={ICON} />
        <span className={label}>{text}</span>
      </InertButton>
    );
  }

  return (
    <div className="min-h-screen bg-background">
      <nav
        aria-label="Main"
        className={cn(
          "fixed inset-y-0 left-0 z-50 hidden flex-col overflow-y-auto overflow-x-hidden border-r bg-background px-3 pb-5 pt-2 transition-[width] duration-300 md:flex",
          narrow ? "w-[72px]" : "w-[72px] xl:w-[244px]",
        )}
      >
        <Link
          to="/"
          aria-label="Instaclone"
          className={cn(
            "mb-[19px] flex h-[73px] items-center px-3 pt-[25px]",
            !narrow && "xl:pb-4 xl:pt-[37px]",
          )}
        >
          <LogoGlyph className={cn("h-6 w-6 shrink-0", !narrow && "xl:hidden")} />
          <Wordmark className={cn("hidden text-[29px]", !narrow && "xl:block")} />
        </Link>
        <div className="flex flex-1 flex-col gap-1">
          {navLink("/", "Home", (active) => (
            <House className={ICON} strokeWidth={strokeFor(active)} />
          ))}
          <button
            ref={searchButton}
            type="button"
            aria-expanded={searchOpen}
            onClick={() => setSearchOpenedAt(searchOpen ? null : location.key)}
            className={cn(ITEM, searchOpen && "font-bold ring-1 ring-border")}
          >
            <Search className={ICON} strokeWidth={strokeFor(searchOpen)} />
            <span className={label}>Search</span>
          </button>
          {inertItem(Compass, "Explore")}
          {inertItem(Clapperboard, "Reels")}
          <MessagesLink
            unread={unreadChats}
            active={onDirect && !searchOpen}
            className={cn(ITEM, onDirect && !searchOpen && "font-bold")}
            iconClassName={ICON}
          >
            <span aria-hidden="true" className={cn(label, "truncate")}>
              Messages
            </span>
          </MessagesLink>
          {inertItem(Heart, "Notifications")}
          {navLink("/create", "Create", (active) => (
            <SquarePlus className={ICON} strokeWidth={strokeFor(active)} />
          ))}
          {navLink(`/${username}`, username, (active) => (
            <ProfileIcon username={username} url={avatarUrl} active={active} />
          ))}
        </div>
        <MoreMenu placement="up" triggerClassName={ITEM}>
          {(open) => (
            <>
              <Menu className={ICON} strokeWidth={strokeFor(open)} />
              <span className={cn(label, open && "font-bold")}>More</span>
            </>
          )}
        </MoreMenu>
      </nav>

      {searchOpen && (
        <section
          ref={searchPanel}
          aria-label="Search"
          className="fixed inset-y-0 left-[72px] z-40 hidden w-[397px] flex-col rounded-r-2xl border-r bg-background shadow-[4px_0_24px_rgba(0,0,0,0.15)] duration-300 animate-in slide-in-from-left-full md:flex"
        >
          <h2 className="px-6 pb-9 pt-6 text-2xl font-semibold">Search</h2>
          <UserSearchBox
            variant="panel"
            autoFocus
            onSelect={() => setSearchOpenedAt(null)}
            className="flex min-h-0 flex-1 flex-col"
          />
        </section>
      )}

      <header
        className={cn(
          "sticky top-0 z-40 flex h-[60px] items-center gap-1 border-b bg-background pl-4 pr-2 md:hidden",
          onDirect && "hidden",
        )}
      >
        <Link to="/" aria-label="Instaclone" className="mr-auto shrink-0 pt-1">
          <Wordmark className="text-[28px]" />
        </Link>
        <UserSearchBox className="ml-3 min-w-0 max-w-[268px] flex-1" />
        <InertButton aria-label="Notifications" className="p-2">
          <Heart className="h-6 w-6" />
        </InertButton>
        <MessagesLink unread={unreadChats} active={false} className="p-2" iconClassName="h-6 w-6" />
        <MoreMenu placement="down" triggerClassName="p-2">
          {(open) => (
            <>
              <Menu className="h-6 w-6" strokeWidth={strokeFor(open)} />
              <span className="sr-only">More</span>
            </>
          )}
        </MoreMenu>
      </header>

      <main
        className={cn(
          "md:ml-[72px] md:pb-0",
          !inThread && "pb-[calc(3rem+env(safe-area-inset-bottom))]",
          !onDirect && "xl:ml-[244px]",
        )}
      >
        <Outlet />
      </main>

      <nav
        aria-label="Main mobile"
        className={cn(
          "fixed inset-x-0 bottom-0 z-40 border-t bg-background pb-[env(safe-area-inset-bottom)] md:hidden",
          inThread && "hidden",
        )}
      >
        <div className="grid h-12 grid-cols-5">
          <NavLink to="/" end aria-label="Home" className={TAB}>
            {({ isActive }) => <House className="h-6 w-6" strokeWidth={strokeFor(isActive)} />}
          </NavLink>
          <InertButton aria-label="Explore" className={TAB}>
            <Compass className="h-6 w-6" />
          </InertButton>
          <NavLink to="/create" aria-label="Create" className={TAB}>
            {({ isActive }) => <SquarePlus className="h-6 w-6" strokeWidth={strokeFor(isActive)} />}
          </NavLink>
          <InertButton aria-label="Reels" className={TAB}>
            <Clapperboard className="h-6 w-6" />
          </InertButton>
          <NavLink to={`/${username}`} aria-label={username} className={cn(TAB, "group")}>
            {({ isActive }) => (
              <ProfileIcon username={username} url={avatarUrl} active={isActive} />
            )}
          </NavLink>
        </div>
      </nav>
    </div>
  );
}
