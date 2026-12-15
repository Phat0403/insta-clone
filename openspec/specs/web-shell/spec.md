# web-shell Specification

## Purpose

TBD - created by archiving change redesign-web-ui. Update Purpose after archive.

## Requirements

### Requirement: Navigation layout by screen size
The web app SHALL show the signed-in navigation in Instagram's layout for the viewport width. Below 768 px wide it SHALL show a top bar (wordmark, search, notifications, More) and a bottom tab bar (Home, Explore, Create, Reels, profile). From 768 px it SHALL show a left icon rail. From 1280 px it SHALL show a left sidebar with the wordmark and a text label next to each icon.

#### Scenario: Wide screen sidebar
- **WHEN** a signed-in user opens the home page in a 1440 px wide window
- **THEN** a left sidebar shows the wordmark and the labelled items, and "Home" is shown as active

#### Scenario: Phone layout
- **WHEN** a signed-in user opens the home page in a 390 px wide window
- **THEN** a top bar and a bottom tab bar are shown, and no sidebar

### Requirement: Navigation items
The desktop navigation SHALL contain Home, Search, Explore, Reels, Messages, Notifications, Create, the signed-in user's profile (labelled with their username), and More. The item for the current page SHALL be shown as active. Every navigation item SHALL have an accessible name at every width, including the icon-only layouts.

#### Scenario: Icon rail keeps accessible names
- **WHEN** a signed-in user opens the home page in a 1000 px wide window
- **THEN** the left rail shows only icons, and each item still exposes its name to assistive technology

### Requirement: More menu
The navigation SHALL have a "More" button that opens a menu with "Switch appearance" and "Log out", alongside inert entries for features that do not exist. The menu SHALL close on Escape, on a click outside it, and after choosing an entry. It SHALL be operable with the keyboard.

#### Scenario: Open and close with the keyboard
- **WHEN** a user focuses "More", presses Enter, then presses Escape
- **THEN** the menu opens showing "Log out", then closes and focus returns to "More"

### Requirement: Appearance setting
The web app SHALL support a light and a dark appearance. Without a saved choice it SHALL follow the operating system's colour scheme. "Switch appearance" SHALL toggle between them, and the choice SHALL be remembered on that browser across reloads.

#### Scenario: Dark mode is remembered
- **WHEN** a user in light mode chooses "Switch appearance" and reloads the page
- **THEN** the app is shown in dark mode after the reload

### Requirement: Unbuilt features shown as inert controls
Instagram features the app does not implement (Explore, Reels, Messages, Notifications, stories, share, save, saved and tagged tabs, highlights, account switching, "Forgot password?", and "Continue with Google" when Google sign-in is not configured) SHALL be shown where Instagram shows them, as controls that perform no action, send no request and do not navigate. They SHALL be marked as unavailable to assistive technology and show a "Coming soon" hint on hover.

#### Scenario: Inert control does nothing
- **WHEN** a user clicks "Messages" in the navigation
- **THEN** the page and URL stay the same and no request is sent

### Requirement: Stories tray on the home feed
The home feed SHALL show a horizontal stories tray above the posts with the signed-in user first and then the distinct authors of the loaded feed posts, as inert controls. It SHALL scroll horizontally without moving the page.

#### Scenario: Tray lists feed authors once
- **WHEN** the loaded feed has three posts by `bob` and one by `cat`
- **THEN** the tray shows the signed-in user, then `bob` and `cat`, each once

### Requirement: Feed side column
From 1280 px wide, the home page SHALL show a right column with the signed-in user's avatar, username and display name linking to their profile, followed by the footer links (inert) and the copyright line.

#### Scenario: Side column on a wide screen
- **WHEN** a signed-in user opens the home page in a 1440 px wide window
- **THEN** the right column shows their username linking to their profile
