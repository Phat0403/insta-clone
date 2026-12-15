# Proposal

## Why

Every feature works end to end, but the web app still looks like default shadcn components: a top bar, plain bordered cards and generic forms. For a portfolio Instagram clone, the first impression is the UI, and the reviewer should recognize Instagram within seconds.

## What Changes

- Instagram-style app layout. Phones get a top bar and a bottom tab bar. Tablets get a left icon rail, and wide screens a left sidebar with labels. A "More" menu holds "Switch appearance" (light/dark, remembered) and "Log out".
- Search moves from the top bar into a slide-out panel opened from "Search" in the navigation. On phones it stays in the top bar.
- Instagram features that do not exist yet are shown as inert controls (no action, marked "Coming soon"), so the layout matches Instagram without pretending they work: Explore, Reels, Messages, Notifications, stories, share, save, highlights tabs, "Forgot password?", "Log in with Facebook".
- Feed: a stories tray (inert) above Instagram-style posts. Each post shows the author with time, a post menu, the photo carousel with dots, and Like / Comment / Share / Save actions. Then come the likes, the caption and a comments link. Double-tap on the photo likes the post with a heart animation. On wide screens a right column shows the signed-in account and the footer.
- Post page in Instagram's desktop layout: photos on the left; on the right the author header, the caption and comments, the actions and the comment box. The author deletes the post from the post menu instead of a standalone button.
- Profile in Instagram's layout: large avatar, username with actions, counts, name and bio, Posts / Saved / Tagged tabs and a tight 3-column grid.
- Login, sign-up, create post, edit profile and follower lists restyled to Instagram's look (wordmark logo, compact inputs, blue primary buttons, "OR" dividers).
- Frontend only: no API, database or worker change.

## Capabilities

### New Capabilities

- `web-shell`: the web app's navigation layout per screen size, the More menu, the light/dark appearance setting, and how not-yet-built Instagram features appear.

### Modified Capabilities

- `user-search`: the web search box opens from the navigation as a panel on larger screens instead of sitting in a top bar.
- `user-auth`: logging out from the web happens through the More menu.
- `post-likes`: double-tapping a post's photo likes it.

## Impact

- `web/src`: `components/AppShell.tsx` rewritten (sidebar, rail, mobile bars, search panel, More menu), new shared inert-control and wordmark components, every feature page restyled. API calls, hooks and routes stay as they are.
- New dependency: `@fontsource/grand-hotel` (SIL OFL 1.1) for the wordmark, bundled with the app (no font CDN).
- Tests: Vitest and Playwright selectors follow the moved controls (log out in the More menu, search behind the Search button, delete post in the post menu).
- No backend, API, OpenAPI or deployment change.
