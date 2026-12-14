# Spec Delta

## ADDED Requirements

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
