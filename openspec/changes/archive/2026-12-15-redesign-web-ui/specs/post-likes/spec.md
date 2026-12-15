## ADDED Requirements

### Requirement: Web double-tap to like
In the web app, double-clicking or double-tapping a published post's photo SHALL like the post if the user does not like it yet, and SHALL show a heart animation over the photo either way. It SHALL never unlike. The Like button SHALL then show the liked state and the count SHALL include the like, as with the button.

#### Scenario: Double-tap likes
- **WHEN** a user who does not like a post double-clicks its photo in the feed
- **THEN** a heart animation plays, the Like button shows the liked state and the count increases by one

#### Scenario: Double-tap never unlikes
- **WHEN** a user who already likes a post double-clicks its photo
- **THEN** the heart animation plays and the post stays liked with the same count
