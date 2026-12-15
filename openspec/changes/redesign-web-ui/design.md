# Design

## Context

The web app (React 19, Vite, Tailwind 3 with shadcn-style tokens in `src/index.css`, lucide icons, TanStack Query) has every page from the earlier changes. `AppShell` is a top bar with search, three links and a "Log out" button, plus a 3-item mobile bottom bar. The pages use shadcn `Card`/`Button`. The colour tokens are already Instagram's: primary `#0095f6`, black/white backgrounds, light and dark palettes under `.dark` (never switched on). The motivation is in proposal.md, the behavior in the specs.

## Goals / Non-Goals

**Goals:**
- At a glance the app reads as Instagram at phone, tablet and desktop widths, in light and dark.
- Every existing flow keeps working, with the same API calls, routes and data hooks.
- Accessible names and test ids stay stable. The only exceptions are the three controls that move: "Log out" into the More menu, the search box behind "Search", and "Delete post" into the post menu.

**Non-Goals:**
- Opening a post as a modal over the feed or grid. `/p/:id` stays a page, and links keep working when opened in a new tab.
- Any backend data for the inert features: no suggestions, notification counts, stories or saved posts. Inert controls never show invented data.
- Pixel-perfect copies of Instagram's proprietary icons or logo. Lucide icons and a script-font wordmark stand in.

## Decisions

### D1. One shell, three layouts, chosen by CSS breakpoints
`AppShell` renders the desktop navigation (`<nav aria-label="Main">`) and the phone bars (`<nav aria-label="Main mobile">`, top `<header>`). Tailwind `md:` (768 px) and `xl:` (1280 px) classes show the right one. The hidden layout is `display: none`, so it is out of the accessibility tree. Under 768 px only the phone bars exist for users.
- From 768 px: fixed left rail, 72 px, icons only.
- From 1280 px: fixed left sidebar, 244 px, wordmark and labels.
- Main content is offset by the rail or sidebar width.

Text labels in the rail use `sr-only xl:not-sr-only` instead of `hidden`, so the icon-only rail keeps accessible names (spec "Icon rail keeps accessible names"). When the search panel is open, the sidebar collapses to the rail at every width (Instagram does the same), so labels become `sr-only` while it is open.
*Alternative:* `matchMedia` in JavaScript to render one layout. Rejected: it adds a render-time branch, makes server/first render guess, and buys nothing over CSS.

### D2. Inert controls are one component
`components/InertButton.tsx` renders `<button type="button" aria-disabled="true" title="Coming soon">` with no handler. It looks like a live control (same hover), because the point is the look. `aria-disabled` tells assistive technology the control is unavailable, and `title` gives sighted users the same hint. Every unbuilt feature uses it, so the spec "Unbuilt features shown as inert controls" holds in one place, and a later change that builds a feature swaps one component.
*Alternative:* `disabled` attribute. Rejected: disabled buttons are greyed out and skip focus, which breaks the Instagram look the user asked for.

### D3. Accessible names of new controls avoid existing test names
Playwright's `getByRole(..., { name })` matches substrings case-insensitively. New controls must not contain the names existing tests use on the same page. "Post" (comment submit) is the risky one: the post menu button is "More options", not "Post options". The inert actions use Instagram's own labels: "Comment" (a real link to the post), "Share", "Save", "Messages", "Notifications".

### D4. Appearance
`lib/theme.ts` reads `localStorage["theme"]` (`"light"` or `"dark"`) and falls back to `prefers-color-scheme`. It toggles the `dark` class on `<html>`. `main.tsx` applies it before the first render, so there is no flash. "Switch appearance" in the More menu calls the toggle and saves the choice. No React context is needed: the CSS variables do the rest.

### D5. More menu and post menu are small disclosure popovers, no new UI library
Both are a button with `aria-expanded`/`aria-haspopup="menu"` and a `role="menu"` list of `role="menuitem"` buttons. They close on Escape (focus back to the trigger), on an outside pointerdown and after a choice. Arrow keys move between items. Radix DropdownMenu would add a dependency for two menus. The existing `UserSearchBox` already handles outside clicks and Escape the same way.

### D6. Double-tap like
`Carousel` gets an optional `onDoubleTap`. `PostCard` and the post page pass a handler that calls the existing `useSetLiked(post.id).mutate(true)` only when `!post.likedByMe`, and in every case shows a white heart that scales in and fades (CSS keyframes, about 900 ms, `motion-reduce` shows it without scaling). It uses `onDoubleClick`. Mobile browsers fire `dblclick` for a double tap when the element has `touch-action: manipulation`, so double-tap does not zoom. Carousel arrows and dots stop propagation, so double-clicking them does not like.
*Alternative:* custom timing on pointer events. Rejected: duplicates what the browser already detects.

### D7. Wordmark
"Instaclone" in Grand Hotel (SIL OFL 1.1), self-hosted through `@fontsource/grand-hotel` (latin subset, `font-display: swap`). Tailwind `font-wordmark`. It is used in the sidebar, the phone top bar and the login/sign-up cards. The `<title>` stays "insta-clone". The font is added to `THIRD_PARTY_NOTICES.md`.

### D8. Visual vocabulary
These are Instagram's measurements. Shared values live in Tailwind classes and the button variants, not per page.

| Element | Light / dark |
|---|---|
| Page background | `bg-background` (#fff / #000) |
| Hairlines | `border-border` (#dbdbdb / #262626) |
| Primary button | `bg-primary` #0095f6, `rounded-lg`, `h-8 px-4 text-sm font-semibold` |
| Secondary button | `bg-secondary` (#efefef / #363636), same shape |
| Secondary text | `text-muted-foreground` (#737373 / #a8a8a8) |
| Like red | `#ff3040` |

- Feed column: 470 px, posts separated by a hairline, no card border on phones, a border only from `md`.
- Story ring: 2 px Instagram gradient (`bg-brand`) around a 2 px background gap.
- Icons: 24 px, stroke 2. The active nav item is bolder (stroke 2.75) and its label `font-bold`.

`Button` variant/size defaults in `components/ui/button.tsx` change to these shapes once, for every page.

### D9. Stories tray contents
The stories tray derives authors from the already-loaded feed pages: the distinct `author`s in feed order, excluding the viewer, capped at 20. That needs no request and no invented data. Each entry is an inert button with the avatar, a gradient ring and the username truncated under it. The viewer's entry is first and labelled "Your story".

## Risks / Trade-offs

- [Visual regressions are not caught by unit tests] → Playwright E2E still drives every flow through the new UI. The change is reviewed with screenshots at 390 px, 1000 px and 1440 px in light and dark.
- [Inert controls can look like bugs] → `title="Coming soon"`, `aria-disabled`, and the README lists which controls are inert.
- [Fixed sidebar overlaps content on short or narrow windows] → Main content is offset by the same width classes as the nav, and the sidebar scrolls internally when it is taller than the window.
- [Moving "Log out" into a menu breaks the E2E `login` helper and the auth tests] → The tests update with this change. The helper waits for the "Main" navigation instead of the "Log out" button, and a `logout` helper opens the More menu.

## Migration Plan

Frontend only, shipped with the web build. Rollback is reverting the commit. No data or API compatibility concerns.
