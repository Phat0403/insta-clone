# Tasks

## 1. Shared foundations

- [x] 1.1 Add `@fontsource/grand-hotel`, the `font-wordmark` Tailwind family and a `Wordmark` component; credit the font in `web/THIRD_PARTY_NOTICES.md`; verify `npm run build` bundles the font file (no CDN request).
- [x] 1.2 Add `InertButton` (design D2) and the Instagram button shapes in `components/ui/button.tsx` (design D8), plus an optional gradient story ring on `UserAvatar`; verify with a Vitest test that clicking an `InertButton` calls nothing and it exposes `aria-disabled="true"` and the "Coming soon" hint.
- [x] 1.3 Add `lib/theme.ts` (stored choice, falls back to `prefers-color-scheme`, toggles `dark` on `<html>`) and apply it in `main.tsx` before rendering; verify with Vitest tests for the stored choice, the system fallback and the toggle saving the choice.

## 2. App shell

- [x] 2.1 Rewrite `AppShell`: phone top bar and bottom tab bar, icon rail from 768 px, labelled sidebar from 1280 px, active item, accessible names in every layout, inert Explore/Reels/Messages/Notifications; verify with Vitest tests for the item names and the active item, and screenshots at 390, 1000 and 1440 px.
- [x] 2.2 Add the More menu (Switch appearance, Log out, inert entries; Escape, outside click, keyboard) and update the logout tests (`AppRoutes.test.tsx`, E2E `support.ts` helpers, `auth.spec.ts`, `comments.spec.ts`, `profile.spec.ts`); verify the Vitest menu tests and those E2E specs pass.
- [x] 2.3 Move search into the slide-out panel from "Search" (sidebar collapses to the rail while open; focus moves into the box; closes on Escape, Search again, outside click, selection), and keep it in the phone top bar; update `search.spec.ts`; verify with Vitest panel tests and the search E2E.

## 3. Feed and posts

- [x] 3.1 Restyle `PostCard`: header with ringed avatar, username, time and an inert "More options"; actions row Like, Comment (link), Share and Save (inert); likes, caption, comments link; verify the existing feed and posts Vitest tests pass with unchanged names.
- [x] 3.2 Add double-tap to like on the carousel (design D6) with the heart animation; verify with Vitest tests that a double click likes once, never unlikes, and that double-clicking the arrows does not like.
- [x] 3.3 Add the stories tray and the wide-screen side column to `HomePage`, and restyle the empty and caught-up states; verify with a Vitest test that the tray lists the viewer first and each feed author once.
- [x] 3.4 Restyle the post page in Instagram's desktop layout and move "Delete post" into the post menu, with the existing confirmation; update `posts.test.tsx` and E2E `posts.spec.ts`; verify those pass.
- [x] 3.5 Restyle the comments list and form and the processing/failed post panels; verify `comments.test.tsx` and `processing.test.tsx` pass.

## 4. Profile and people

- [x] 4.1 Restyle `ProfilePage` (avatar, username row with Edit profile or Follow plus inert Message and options, counts, name and bio, inert highlights) and the Posts/Saved/Tagged tabs (Saved and Tagged inert); verify `ProfilePage.test.tsx` passes with unchanged names.
- [x] 4.2 Restyle `ProfilePostsGrid` as a tight 3-column grid with a hover overlay and the multi-photo icon; verify the grid tests pass.
- [x] 4.3 Restyle the follower and following lists (Instagram list rows with avatars) and the follow buttons; verify `follow.test.tsx` and the follow E2E pass.
- [x] 4.4 Restyle edit profile and the avatar editor in Instagram's settings style; verify `AvatarEditor.test.tsx` and the profile and avatar E2E specs pass.

## 5. Auth and create

- [x] 5.1 Restyle login and sign-up as Instagram's cards (wordmark, compact inputs with floating labels, inert "Forgot password?" and "Log in with Facebook", "OR" divider, switch card); verify the auth Vitest tests and `auth.spec.ts` pass with unchanged labels.
- [x] 5.2 Restyle create post as Instagram's "Create new post" dialog-style card (drop area, "Select from computer", preview, caption, Share); verify the posts and media E2E specs pass.

## 6. Integration check

- [x] 6.1 Run web format, lint, typecheck, Vitest and the full Playwright suite against the compose stack. Review screenshots of home, post, profile, login and create at 390, 1000 and 1440 px in light and dark mode. List the inert controls in the README.

## Workflow follow-up

- Archive the change after merge (`openspec archive redesign-web-ui`); verify `openspec/specs/web-shell/spec.md` exists.
