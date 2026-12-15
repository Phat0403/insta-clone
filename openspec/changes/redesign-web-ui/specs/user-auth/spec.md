## MODIFIED Requirements

### Requirement: Web protected routes
The web app SHALL redirect unauthenticated visitors who open a protected page to the login page and return them to the originally requested page after login. "Log out" SHALL be reachable from the navigation's More menu at every screen size, and logout SHALL return the user to the login page.

#### Scenario: Redirect to login and back
- **WHEN** a signed-out visitor opens `/ana_dev`
- **THEN** the login page is shown, and after logging in the visitor lands on `/ana_dev`

#### Scenario: Logout from the web
- **WHEN** a signed-in user opens the More menu and clicks "Log out"
- **THEN** the login page is shown and reloading the page does not restore the session
