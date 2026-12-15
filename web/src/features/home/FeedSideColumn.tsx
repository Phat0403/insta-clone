import { Link } from "react-router-dom";
import { InertButton } from "@/components/InertButton";
import { UserAvatar } from "@/components/UserAvatar";

const FOOTER_LINKS = [
  "About",
  "Help",
  "Press",
  "API",
  "Jobs",
  "Privacy",
  "Terms",
  "Locations",
  "Language",
];

/**
 * The home page's right column from 1280 px: the viewer, linking to their profile, then
 * Instagram's footer. Switching accounts and the footer pages do not exist, so they are inert.
 */
export function FeedSideColumn({
  username,
  displayName,
  avatarUrl,
}: {
  username: string;
  displayName: string | null | undefined;
  avatarUrl: string | null | undefined;
}) {
  return (
    <aside aria-label="Your account" className="hidden w-[319px] shrink-0 pt-9 xl:block">
      <div className="flex items-center gap-3 px-4">
        <Link to={`/${username}`} tabIndex={-1} aria-hidden="true">
          <UserAvatar username={username} url={avatarUrl} className="h-11 w-11 text-lg" />
        </Link>
        <div className="min-w-0 flex-1 text-sm">
          <Link to={`/${username}`} className="block truncate font-semibold">
            {username}
          </Link>
          {displayName && <p className="truncate text-muted-foreground">{displayName}</p>}
        </div>
        <InertButton className="text-xs font-semibold text-primary hover:text-foreground">
          Switch
        </InertButton>
      </div>
      <footer className="mt-8 px-4 text-xs text-muted-foreground/70">
        <ul className="flex flex-wrap gap-x-1 leading-5">
          {FOOTER_LINKS.map((label, at) => (
            <li key={label} className="flex gap-x-1">
              <InertButton className="hover:underline">{label}</InertButton>
              {at < FOOTER_LINKS.length - 1 && <span aria-hidden="true">·</span>}
            </li>
          ))}
        </ul>
        <p className="mt-4 uppercase">© 2026 Instaclone</p>
      </footer>
    </aside>
  );
}
