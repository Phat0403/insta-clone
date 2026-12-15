// Instagram's navigation: a top bar and bottom tab bar on phones, an icon rail from 768 px and a
// labelled sidebar from 1280 px. CSS breakpoints pick the layout; the hidden ones are display:none.
import { useQuery } from "@tanstack/react-query";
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
import { useEffect, useRef, useState, type ReactNode } from "react";
import { Link, NavLink, Outlet, useLocation } from "react-router-dom";
import { useAuth } from "@/auth/useAuth";
import { InertButton } from "@/components/InertButton";
import { MoreMenu } from "@/components/MoreMenu";
import { UserAvatar } from "@/components/UserAvatar";
import { Wordmark } from "@/components/Wordmark";
import { fetchProfile, profileKey } from "@/features/profile/profileApi";
import { UserSearchBox } from "@/features/search/UserSearchBox";
import { cn } from "@/lib/utils";

const ITEM =
  "group flex h-12 w-full items-center gap-4 rounded-lg p-3 text-base transition-colors hover:bg-black/5 dark:hover:bg-white/10";
const ICON = "h-6 w-6 shrink-0 transition-transform group-hover:scale-105";
const TAB = "flex h-full items-center justify-center";
const strokeFor = (active: boolean) => (active ? 2.75 : 2);

/** The signed-in user's avatar if their profile is already cached; never fetches it. */
function useCachedAvatarUrl(username: string) {
  const { data } = useQuery({
    queryKey: profileKey(username),
    queryFn: () => fetchProfile(username),
    enabled: false,
  });
  return data?.avatarUrl ?? null;
}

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

export function AppShell() {
  const { state } = useAuth();
  const username = state.user?.username ?? "";
  const avatarUrl = useCachedAvatarUrl(username);
  const location = useLocation();
  // The panel belongs to the page it was opened on: any navigation closes it.
  const [searchOpenedAt, setSearchOpenedAt] = useState<string | null>(null);
  const searchOpen = searchOpenedAt === location.key;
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

  // Labels show next to the icons only in the wide sidebar, which collapses while searching.
  const label = searchOpen ? "sr-only" : "sr-only xl:not-sr-only";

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
          searchOpen ? "w-[72px]" : "w-[72px] xl:w-[244px]",
        )}
      >
        <Link
          to="/"
          aria-label="Instaclone"
          className={cn(
            "mb-[19px] flex h-[73px] items-center px-3 pt-[25px]",
            !searchOpen && "xl:pb-4 xl:pt-[37px]",
          )}
        >
          <LogoGlyph className={cn("h-6 w-6 shrink-0", !searchOpen && "xl:hidden")} />
          <Wordmark className={cn("hidden text-[29px]", !searchOpen && "xl:block")} />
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
          {inertItem(Send, "Messages")}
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

      <header className="sticky top-0 z-40 flex h-[60px] items-center gap-1 border-b bg-background pl-4 pr-2 md:hidden">
        <Link to="/" aria-label="Instaclone" className="mr-auto shrink-0 pt-1">
          <Wordmark className="text-[28px]" />
        </Link>
        <UserSearchBox className="ml-3 min-w-0 max-w-[268px] flex-1" />
        <InertButton aria-label="Notifications" className="p-2">
          <Heart className="h-6 w-6" />
        </InertButton>
        <MoreMenu placement="down" triggerClassName="p-2">
          {(open) => (
            <>
              <Menu className="h-6 w-6" strokeWidth={strokeFor(open)} />
              <span className="sr-only">More</span>
            </>
          )}
        </MoreMenu>
      </header>

      <main className="pb-[calc(3rem+env(safe-area-inset-bottom))] md:ml-[72px] md:pb-0 xl:ml-[244px]">
        <Outlet />
      </main>

      <nav
        aria-label="Main mobile"
        className="fixed inset-x-0 bottom-0 z-40 border-t bg-background pb-[env(safe-area-inset-bottom)] md:hidden"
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
