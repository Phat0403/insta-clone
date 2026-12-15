## MODIFIED Requirements

### Requirement: Unbuilt features shown as inert controls
Instagram features the app does not implement (Explore, Reels, Messages, Notifications, stories, share, save, saved and tagged tabs, highlights, account switching, "Forgot password?", and "Continue with Google" when Google sign-in is not configured) SHALL be shown where Instagram shows them, as controls that perform no action, send no request and do not navigate. They SHALL be marked as unavailable to assistive technology and show a "Coming soon" hint on hover.

#### Scenario: Inert control does nothing
- **WHEN** a user clicks "Messages" in the navigation
- **THEN** the page and URL stay the same and no request is sent
