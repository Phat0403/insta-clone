# user-profile Specification

## Purpose

Gives every user a public profile, reachable by username, that shows their identity (username, display name, bio) and how active and connected they are (posts, followers and following counts), and lets users edit their own display name and bio.

## Requirements

### Requirement: View profile by username
A signed-in user SHALL be able to read any user's profile by username. The lookup SHALL be case-insensitive. The profile SHALL contain the user's id (as a string), username, display name (or null), bio (or null), posts count, followers count and following count. An unknown username SHALL respond 404 with problem+json.

#### Scenario: Read another user's profile
- **WHEN** user `bob` requests the profile of `ana_dev`
- **THEN** the system responds 200 with her id as a string, username `ana_dev`, display name, bio and the three counts

#### Scenario: Case-insensitive lookup
- **WHEN** a user requests the profile `Ana_Dev`
- **THEN** the system responds with the profile of `ana_dev`

#### Scenario: Unknown username
- **WHEN** a user requests the profile `nobody_here`
- **THEN** the system responds 404 with problem+json

### Requirement: Profile counts
A profile SHALL expose a posts count, a followers count and a following count as non-negative integers. A newly created account SHALL have all three counts equal to 0, and a newly created account's display name and bio SHALL be null.

#### Scenario: New account profile
- **WHEN** a user signs up as `new_user` and anyone reads the profile `new_user`
- **THEN** posts, followers and following counts are 0 and display name and bio are null

### Requirement: Edit own profile
A signed-in user SHALL be able to update their own display name and bio, each independently: fields omitted from the request stay unchanged, and an explicit empty value clears the field to null. The response SHALL be the updated profile. A user SHALL NOT be able to edit another user's profile.

#### Scenario: Update display name only
- **WHEN** `ana_dev` with bio `Hi` updates only her display name to `Ana Nguyen`
- **THEN** the response shows display name `Ana Nguyen` and bio `Hi`
- **AND** other users reading `ana_dev` see the new display name

#### Scenario: Clear bio
- **WHEN** `ana_dev` updates her bio to an empty string
- **THEN** her profile shows a null bio

#### Scenario: No way to target another user
- **WHEN** `bob` sends a profile update
- **THEN** only `bob`'s profile changes

### Requirement: Display name rules
A display name SHALL be trimmed of leading and trailing whitespace and SHALL then be at most 50 characters (Unicode code points). It SHALL NOT contain line breaks or other control characters. A value that is empty after trimming SHALL be stored as null.

#### Scenario: Too long display name
- **WHEN** a user sets a display name of 51 characters
- **THEN** the system responds 400 with a field error for the display name and the profile is unchanged

#### Scenario: Whitespace is trimmed
- **WHEN** a user sets the display name `  Ana  `
- **THEN** the stored display name is `Ana`

#### Scenario: Control characters rejected
- **WHEN** a user sets a display name containing a line break
- **THEN** the system responds 400 with a field error for the display name

### Requirement: Bio rules
A bio SHALL be trimmed of leading and trailing whitespace and SHALL then be at most 150 characters (Unicode code points). Line breaks SHALL be allowed and stored as `\n`; other control characters SHALL be rejected. A value that is empty after trimming SHALL be stored as null.

#### Scenario: Multi-line bio accepted
- **WHEN** a user sets a bio of two lines totalling 40 characters
- **THEN** the bio is stored and returned with the line break preserved

#### Scenario: Too long bio
- **WHEN** a user sets a bio of 151 characters
- **THEN** the system responds 400 with a field error for the bio and the profile is unchanged

### Requirement: Web profile page
The web app SHALL show a profile page at `/{username}` displaying the username, display name (falling back to the username when null), bio with its line breaks, and the posts, followers and following counts. On the signed-in user's own profile it SHALL show an "Edit profile" button; on other profiles it SHALL NOT. The navigation SHALL link to the signed-in user's own profile.

#### Scenario: Own profile
- **WHEN** `ana_dev` opens `/ana_dev`
- **THEN** she sees her profile with an "Edit profile" button

#### Scenario: Other profile
- **WHEN** `bob` opens `/ana_dev`
- **THEN** he sees her profile and no "Edit profile" button

#### Scenario: Unknown profile page
- **WHEN** a user opens `/nobody_here`
- **THEN** the page shows a "user not found" message

### Requirement: User text rendered safely
The web app SHALL render display names and bios as plain text, never interpreting them as HTML or script.

#### Scenario: Markup in bio is shown literally
- **WHEN** a user's bio is `<img src=x onerror=alert(1)>` and someone opens their profile
- **THEN** the bio text is shown literally and no script runs

### Requirement: Web edit profile page
The web app SHALL provide an edit page at `/accounts/edit`, prefilled with the current display name and bio, showing remaining characters for each field and field errors from the API. Saving SHALL return to the user's profile page showing the updated values.

#### Scenario: Edit and save
- **WHEN** `ana_dev` changes her display name and bio on `/accounts/edit` and saves
- **THEN** she is taken to `/ana_dev`, which shows the new display name and bio

#### Scenario: Validation error shown
- **WHEN** the API rejects the bio as too long
- **THEN** the page shows the error under the bio field and keeps the user's input

### Requirement: Profile avatar
A user SHALL be able to set their avatar to one of their own `UPLOADED` media items, replace it with another, or remove it. Every profile representation SHALL include the avatar's public URL, or null when the user has no avatar. Media that is not owned by the user or not `UPLOADED`, or that is already attached to a post, SHALL be rejected and the current avatar kept.

#### Scenario: Avatar set
- **WHEN** a user sets their avatar to a media item they uploaded and confirmed
- **THEN** the response is 200 and their profile, as seen by any signed-in user, shows that media's public URL as the avatar

#### Scenario: Avatar replaced
- **WHEN** a user with an avatar sets a different uploaded media item as avatar
- **THEN** the profile shows the new avatar URL and the previous avatar media becomes unattached

#### Scenario: Avatar removed
- **WHEN** a user removes their avatar
- **THEN** the response is 204 and their profile shows a null avatar URL

#### Scenario: Pending media rejected
- **WHEN** a user sets their avatar to a media item that is still `PENDING`
- **THEN** the response is 409 and the current avatar is unchanged

#### Scenario: Another user's media rejected
- **WHEN** a user sets their avatar to a media item owned by someone else
- **THEN** the response is 404 and the current avatar is unchanged
